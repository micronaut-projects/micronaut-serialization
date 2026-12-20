/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.serde.support;

import io.micronaut.context.ApplicationContextLifeCycle;
import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanDependencyGraph;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.ConfigurableBeanContext;
import io.micronaut.context.RuntimeBeanDefinition;
import io.micronaut.context.WatchableBeanContext;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.context.processor.ExecutableMethodProcessor;
import io.micronaut.context.reload.ClassChange;
import io.micronaut.context.reload.ClassChangeEvent;
import io.micronaut.context.reload.ReloadStrategy;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospectionReference;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.EnumBeanIntrospection;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.DelegatingBeanDefinition;
import io.micronaut.inject.qualifiers.AnyQualifier;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback;
import io.micronaut.serde.util.GeneratedSerdeEnumUtil;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Rebuilds the serde registry, and the object mappers made from it, when what they were built from
 * changes in development mode: a serializer or deserializer definition added or removed, or a reload
 * that changes a serializable type. It exists only in development mode, so nothing of it is on the
 * path of a serialization: the registry and the mappers are recreated as beans, and the next lookup
 * or injection gets the new ones.
 *
 * <p>The registry is recreated through {@link WatchableBeanContext#recreate(Object)}, which destroys the beans
 * that received it, the object mappers among them, as the dependency graph of a development context records,
 * so that they are created again on top of the new registry. A context that does not track bean dependencies
 * recreates nothing: the registry is kept, rather than replaced under beans that would keep the old one, and
 * the change is seen after a restart.</p>
 *
 * <p>A bean that received the registry, a mapper, or any of their dependents through a provider, such as a
 * {@code BeanProvider<JsonMapper>}, is not a dependent the graph destroys with them: the provider resolves the bean
 * on each call. Such a bean may still keep what it resolved, or a mapper it derived from it with
 * {@code cloneWithConfiguration}, {@code cloneWithViewClass} or {@code createSpecific}, which hold the registry they
 * were made from; the JSON media type codec of core keeps the mapper its provider gave it, for instance. The reloader
 * therefore recreates these beans too, after the registry, so that they derive their mappers again from the new one:
 * those of a registry that was replaced only, a singleton that owns a prototype holding one included, and each after
 * the holders it holds through a provider, so that it does not resolve one that a later recreation retires (see
 * {@link ProviderHolders}). A derived mapper is never changed or tracked: nothing of the serialization path, the clones included, knows of
 * development mode. A mapper derived by code that the graph does not see, such as a bean that looks the mapper up in
 * the context, follows only when that bean is recreated.</p>
 *
 * <p>It holds the context only, never the registry or a mapper: a bean that received the registry is
 * a dependent of it, which recreating the registry would destroy along with its watches.</p>
 *
 * @author graemerocher
 * @since 3.3.0
 */
@Internal
@Context
@DevelopmentActive
final class DevelopmentSerdeReloader {

    private static final Logger LOG = LoggerFactory.getLogger(DevelopmentSerdeReloader.class);
    private static final String INTROSPECTION_SUFFIX = "$Introspection";

    private final BeanContext beanContext;

    /**
     * @param beanContext The context, watched when it can be
     */
    DevelopmentSerdeReloader(BeanContext beanContext) {
        this.beanContext = beanContext;
        if (beanContext instanceof WatchableBeanContext watchable) {
            // the first batch is what the registry will be built from, or was, which the reconciliation below checks:
            // only what changes after it matters
            watchDefinitions(watchable, Serializer.class, "serializer definitions changed");
            watchDefinitions(watchable, Deserializer.class, "deserializer definitions changed");
            // the registry decides at creation whether generated deserializers stand down for the callback
            watchDefinitions(watchable, SerdeDeserializationPreInstantiateCallback.class, "deserialization pre-instantiate callback changed");
            watchable.classChanges().watch(this::onClassChange);
            reconcile();
        }
    }

    private void watchDefinitions(WatchableBeanContext watchable, Class<?> type, String reason) {
        watchable.definitions(type).watch(change -> {
            if (!change.initial()) {
                rebuild(reason);
            }
        });
    }

    private void onClassChange(ClassChangeEvent change) {
        if (change.strategy() != ReloadStrategy.RESTART) {
            invalidateEnumLookups(change);
        }
        if (affectsSerdes(change)) {
            rebuild("serializable classes changed");
        }
    }

    /**
     * Rebuilds a registry created before the definitions were watched, such as one an eager bean resolved, if a
     * definition registered in between, which the first batch of a watch carries rather than a change, is not one it
     * was built from.
     */
    private void reconcile() {
        for (BeanRegistration<SerdeRegistry> registration : beanContext.getActiveBeanRegistrations(SerdeRegistry.class)) {
            if (registration.bean() instanceof DefaultSerdeRegistry registry && !registry.isBuiltFromCurrentDefinitions()) {
                rebuild("a serde registry was built before definitions it misses");
                return;
            }
        }
    }

    /**
     * Forgets the serialized names that generated enum deserializers look values up by, for each enum that a reload
     * redefines in place, itself or its introspection: the class stays the same, so the lookup kept on it would
     * still hold the names it had before.
     *
     * @param change The class change
     */
    private static void invalidateEnumLookups(ClassChangeEvent change) {
        // the loader of the new generation sees the application's introspections, which the shared introspector, read
        // through the reloading thread's loader, may not
        BeanIntrospector introspector = BeanIntrospector.forClassLoader(change.newLoader());
        for (BeanIntrospection<Object> introspection : introspector.findIntrospections(
            reference -> isChanged(reference, change) && reference.isPresent())) {
            if (introspection instanceof EnumBeanIntrospection<?>) {
                GeneratedSerdeEnumUtil.invalidate(introspection.getBeanType());
            }
        }
    }

    /**
     * @param reference A reference to an introspection
     * @param change The class change
     * @return Whether the introspection, a generated class that is its own reference, wherever an import or a mixin
     * put it and however it named it, changed, or the type it is of did
     */
    private static boolean isChanged(BeanIntrospectionReference<?> reference, ClassChangeEvent change) {
        return change.affects(reference.getClass().getName()) || change.affects(reference.getName());
    }

    /**
     * Whether a class change concerns what the registry resolved. A change that restarts the application
     * creates a new registry with the new context. One applied in place does not: the registry caches by
     * class, so a change that retires a classloader leaves it holding classes and serdes of the retired
     * generation, and one that redefines an introspected type in place changes what its serde reads.
     *
     * @param change The class change
     * @return Whether to rebuild the registry
     */
    private static boolean affectsSerdes(ClassChangeEvent change) {
        if (change.strategy() == ReloadStrategy.RESTART) {
            return false;
        }
        if (!change.retiredLoaders().isEmpty()) {
            return true;
        }
        for (ClassChange classChange : change.changes()) {
            String className = classChange.className();
            if (className.endsWith(INTROSPECTION_SUFFIX) || isSerializable(className, change.newLoader())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSerializable(String className, ClassLoader loader) {
        try {
            Class<?> type = Class.forName(className, false, loader);
            return type.isAnnotationPresent(Serdeable.class)
                || type.isAnnotationPresent(Serdeable.Serializable.class)
                || type.isAnnotationPresent(Serdeable.Deserializable.class)
                || type.isAnnotationPresent(Introspected.class)
                || BeanIntrospector.SHARED.findIntrospection(type).isPresent();
        } catch (ClassNotFoundException | LinkageError _) {
            // removed, or not loadable on its own: nothing the registry can have resolved from the new generation
            return false;
        }
    }

    /**
     * Recreates the serde registries the context holds, and with them the object mappers and other beans
     * that received one. Nothing is created that was not created already: a registry or a mapper nobody
     * asked for yet is built from the current definitions when it is first asked for.
     *
     * @param reason Why, for the log
     */
    private void rebuild(String reason) {
        if (!(beanContext instanceof WatchableBeanContext context)) {
            return;
        }
        List<BeanRegistration<SerdeRegistry>> registries = new ArrayList<>(beanContext.getActiveBeanRegistrations(SerdeRegistry.class));
        if (registries.isEmpty()) {
            return;
        }
        LOG.debug("Rebuilding the serde registry: {}", reason);
        ProviderHolders search = providerHolders(context);
        // found before anything is destroyed, while the graph still records what each of them received
        List<List<BeanRegistration<?>>> holdersByRegistry = search == null ? List.of() : search.holdersOf(registries);
        List<List<BeanRegistration<?>>> order = search == null ? List.of() : search.recreationOrder(registries, holdersByRegistry);
        // only the holders of a registry that was replaced: the others hold what is still current
        Set<Object> affected = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < registries.size(); i++) {
            if (recreate(context, registries.get(i)) && !holdersByRegistry.isEmpty()) {
                holdersByRegistry.get(i).forEach(holder -> affected.add(holder.bean()));
            }
        }
        for (List<BeanRegistration<?>> group : order) {
            recreateHolders(context, search, group, affected);
        }
    }

    /**
     * Recreates the holders of a group of {@link ProviderHolders#recreationOrder(List, List)} that hold a registry
     * that was replaced. Holders that wait for each other are all destroyed, with the beans that received them, before
     * any is created again, so that none resolves, and keeps, another that is retired after it; the holders are then
     * created again, in the order of the group, and the beans that received them when they are next asked for, as the
     * dependents of a recreated bean are.
     *
     * <p>Where retiring them together would bypass what the context does when it recreates a bean, they are recreated
     * one by one by the context, and one of them may keep a retired other until the application restarts: when it
     * would destroy a running application lifecycle bean, which the context refuses to stop and restarts the
     * application for instead, or an executable method processor, which it gives its methods again, or when a holder
     * was registered at runtime, or is a bean of a definition of any qualifier created for one, which the context alone
     * creates again under it.</p>
     */
    private void recreateHolders(WatchableBeanContext context, @Nullable ProviderHolders search, List<BeanRegistration<?>> group, Set<Object> affected) {
        List<BeanRegistration<?>> members = new ArrayList<>(group.size());
        for (BeanRegistration<?> holder : group) {
            // one destroyed with a holder recreated before it is created again when it is next asked for
            if (affected.contains(holder.bean()) && beanContext.findBeanRegistration(holder.bean()).isPresent()) {
                members.add(holder);
            }
        }
        if (members.size() == 1 || search == null) {
            recreateOneByOne(context, members);
            return;
        }
        List<BeanRegistration<?>> retired = search.retiredWith(members, beanContext.getActiveBeanRegistrations(Object.class));
        BeanRegistration<?> kept = recreatedByTheContextOnly(retired, members);
        if (kept != null) {
            LOG.debug("Recreating one by one holders that wait for each other, since {} is recreated by the context only: one may keep another retired until the application restarts", kept.getBeanDefinition());
            recreateOneByOne(context, members);
            return;
        }
        recreateTogether(retired, members);
    }

    private static void recreateOneByOne(WatchableBeanContext context, List<BeanRegistration<?>> holders) {
        for (BeanRegistration<?> holder : holders) {
            if (context.recreate(holder.bean())) {
                LOG.debug("Recreated {}, which holds a serde registry or a mapper through a provider", holder.bean());
            }
        }
    }

    /**
     * Destroys the holders of a group and the beans that received them, then creates the holders again.
     *
     * @param retired The registrations to destroy, in the order to destroy them
     * @param members The holders, in the order to create them again
     */
    private void recreateTogether(List<BeanRegistration<?>> retired, List<BeanRegistration<?>> members) {
        for (BeanRegistration<?> registration : retired) {
            if (beanContext.findBeanRegistration(registration.bean()).isPresent()) {
                beanContext.destroyBean(registration);
            }
        }
        for (BeanRegistration<?> holder : members) {
            beanContext.getBean(holder.getBeanDefinition());
        }
        LOG.debug("Recreated together {}, which hold a serde registry or a mapper and each other through providers", members);
    }

    /**
     * The first of the registrations to retire that only the context's recreation handles: a running application
     * lifecycle bean, an executable method processor, a holder registered at runtime, whose definition may only hand
     * back the instance it was given, or a holder of a definition of any qualifier, held under the qualifier it was
     * created for.
     */
    private static @Nullable BeanRegistration<?> recreatedByTheContextOnly(List<BeanRegistration<?>> retired, List<BeanRegistration<?>> members) {
        for (BeanRegistration<?> registration : retired) {
            Object bean = registration.bean();
            if ((bean instanceof ApplicationContextLifeCycle<?> lifeCycle && lifeCycle.isRunning()) || bean instanceof ExecutableMethodProcessor<?>) {
                return registration;
            }
        }
        for (BeanRegistration<?> holder : members) {
            BeanDefinition<?> definition = holder.getBeanDefinition();
            if (definition instanceof RuntimeBeanDefinition<?>
                || (definition instanceof DelegatingBeanDefinition<?> delegating && AnyQualifier.INSTANCE.equals(delegating.getTarget().getDeclaredQualifier()))) {
                return holder;
            }
        }
        return null;
    }

    private static boolean recreate(WatchableBeanContext context, BeanRegistration<SerdeRegistry> registry) {
        if (context.recreate(registry.bean())) {
            return true;
        }
        // no dependency graph, or a registry registered at runtime: kept, and read again after a restart, and the
        // beans holding it through a provider keep what they resolved from it
        LOG.debug("Serde registry {} not rebuilt: the context cannot recreate it and its dependents", registry.getBeanDefinition());
        return false;
    }

    private @Nullable ProviderHolders providerHolders(WatchableBeanContext context) {
        if (context instanceof ConfigurableBeanContext configurable) {
            BeanDependencyGraph graph = configurable.findDependencyGraph().orElse(null);
            if (graph != null) {
                return new ProviderHolders(graph, beanContext.getActiveBeanRegistrations(Object.class));
            }
        }
        return null;
    }
}
