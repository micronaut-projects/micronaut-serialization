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

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanDependencyGraph;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.ConfigurableBeanContext;
import io.micronaut.context.DefaultBeanContext;
import io.micronaut.context.WatchableBeanContext;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.context.reload.ClassChange;
import io.micronaut.context.reload.ClassChangeEvent;
import io.micronaut.context.reload.ReloadStrategy;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanMethod;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.beans.EnumBeanIntrospection;
import io.micronaut.core.reflect.ClassUtils;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Rebuilds the serde registry, and the object mappers made from it, when what they were built from
 * changes in development mode: a serializer or deserializer definition added or removed, or a reload
 * that changes an introspection or retires a classloader. A method body redefined in place, in a serializable
 * class or any other, changes none of that, except in an enum serialized by the value of a {@code @JsonValue}
 * method or property: its deserializer looks the constants up by the values they had when it was created.
 * It exists only in development mode, so nothing of it is on the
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
 * therefore recreates these beans too, after the registry, so that they derive their mappers again from the new one.
 * A derived mapper is never changed or tracked: nothing of the serialization path, the clones included, knows of
 * development mode. A mapper derived by code that the graph does not see, such as a bean that looks the mapper up in
 * the context, follows only when that bean is recreated.</p>
 *
 * <p>Nothing is recreated if that would destroy the running application: stopping an embedded server stops the
 * context. The JSON media type codec is such a holder, since the codec registry and through it the server received
 * the codec. The context refuses such a recreation and counts the refusal, from which a development runtime learns
 * to restart the application, so that the change is applied anyway; the reloader recreates nothing more after a
 * refusal, since the restart builds everything again.</p>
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

    private final BeanContext beanContext;

    /**
     * @param beanContext The context, watched when it can be
     */
    DevelopmentSerdeReloader(BeanContext beanContext) {
        this.beanContext = beanContext;
        if (beanContext instanceof WatchableBeanContext watchable) {
            // the first batch is what the registry was, or will be, built from: only what changes after it matters
            watchable.definitions(Serializer.class).watch(change -> {
                if (!change.initial()) {
                    rebuild("serializer definitions changed");
                }
            });
            watchable.definitions(Deserializer.class).watch(change -> {
                if (!change.initial()) {
                    rebuild("deserializer definitions changed");
                }
            });
            // the registry decides at creation whether generated deserializers stand down for the callback
            watchable.definitions(SerdeDeserializationPreInstantiateCallback.class).watch(change -> {
                if (!change.initial()) {
                    rebuild("deserialization pre-instantiate callback changed");
                }
            });
            watchable.classChanges().watch(change -> {
                if (affectsSerdes(change)) {
                    rebuild("serializable classes changed");
                }
            });
        }
    }

    /**
     * Whether a class change concerns what the registry resolved. A change that restarts the application
     * creates a new registry with the new context. One applied in place does not: the registry caches by
     * class, so a change that retires a classloader leaves it holding classes and serdes of the retired
     * generation, and a changed introspection changes what a serde reads. A class redefined with its structure kept
     * changes neither: the serdes read it through generated classes that did not change, and call its new bodies.
     * An enum serialized by the value of a {@code @JsonValue} method or property is the exception: its serializer
     * calls the new body, but its deserializer looks the constants up by the values it read when it was created.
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
        Set<String> changedTypes = new HashSet<>();
        for (ClassChange classChange : change.changes()) {
            String className = classChange.className();
            if (className.endsWith("$Introspection")) {
                return true;
            }
            changedTypes.add(className);
            // an enum constant with a body is a class nested in the enum, which may override the value method
            for (int i = className.lastIndexOf('$'); i > 0; i = className.lastIndexOf('$', i - 1)) {
                changedTypes.add(className.substring(0, i));
            }
        }
        return !changedTypes.isEmpty() && cachesEnumValues(changedTypes);
    }

    /**
     * Whether a changed class is, or is in the hierarchy of, an enum whose deserializer caches the values of its
     * constants: one serialized by the value of a {@code @JsonValue} method or property, which the runtime enum serde
     * reads once per deserializer. The value method may be a default method of an interface the enum implements, so
     * the hierarchy is matched, as the context matches it for a bean definition. Only enum introspections are
     * loaded, which the generated references are themselves.
     *
     * @param typeNames The names of the changed classes and of the classes enclosing them
     * @return Whether a deserializer created before the change may hold values the new bodies no longer return
     */
    private static boolean cachesEnumValues(Set<String> typeNames) {
        Collection<BeanIntrospection<Object>> introspections = BeanIntrospector.SHARED.findIntrospections(
            reference -> reference instanceof EnumBeanIntrospection<?> || typeNames.contains(reference.getName())
        );
        for (BeanIntrospection<?> introspection : introspections) {
            if (introspection instanceof EnumBeanIntrospection<?> && hasValueMember(introspection) && inHierarchy(introspection.getBeanType(), typeNames)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inHierarchy(Class<?> type, Set<String> typeNames) {
        for (Class<?> supertype : ClassUtils.resolveHierarchy(type)) {
            if (typeNames.contains(supertype.getName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasValueMember(BeanIntrospection<?> introspection) {
        for (BeanMethod<?, ?> method : introspection.getBeanMethods()) {
            if (method.getAnnotationMetadata().hasDeclaredAnnotation(SerdeConfig.SerValue.class)) {
                return true;
            }
        }
        for (BeanProperty<?, ?> property : introspection.getBeanProperties()) {
            if (property.getAnnotationMetadata().hasDeclaredAnnotation(SerdeConfig.SerValue.class)) {
                return true;
            }
        }
        return false;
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
        BeanDependencyGraph graph = context instanceof ConfigurableBeanContext configurable ? configurable.findDependencyGraph().orElse(null) : null;
        // found before anything is destroyed, while the graph still records what each of them received
        List<Object> lazyHolders = graph == null ? List.of() : lazyHolders(graph, registries);
        for (BeanRegistration<SerdeRegistry> registry : registries) {
            long refusals = refusals();
            if (!context.recreate(registry.bean())) {
                if (refusals() > refusals) {
                    // the context kept it, since it would have stopped the running application, and counted the
                    // refusal, from which a development runtime restarts the application
                    LOG.debug("Serde registry {} not rebuilt: recreating it would stop the running application", registry.getBeanDefinition());
                    return;
                }
                // no dependency graph, or a registry registered at runtime: kept, and read again after a restart
                LOG.debug("Serde registry {} not rebuilt: the context cannot recreate it and its dependents", registry.getBeanDefinition());
            }
        }
        for (Object holder : lazyHolders) {
            long refusals = refusals();
            if (context.recreate(holder)) {
                LOG.debug("Recreated {}, which holds a serde registry or a mapper through a provider", holder);
            } else if (refusals() > refusals) {
                // kept and counted, as a registry is: the restart that follows builds the remaining holders again
                LOG.debug("{} not recreated: recreating it would stop the running application", holder);
                return;
            }
            // otherwise destroyed with a holder recreated before it
        }
    }

    /**
     * How many recreations the context refused on this thread because they would have stopped the running application.
     * The context counts a refusal for the development runtime, which restarts the application; the count tells a
     * refused recreation apart from one of a bean the context does not hold, for which a recreation also returns false.
     *
     * @return The refusals so far on this thread, or 0 for a context that refuses nothing
     */
    private long refusals() {
        return beanContext instanceof DefaultBeanContext context ? context.refusedRecreationsOnCurrentThread() : 0;
    }

    /**
     * The singletons that received, through a provider, a registry, or a bean that recreating the registries
     * destroys, such as a mapper, and that are not destroyed with them: what they resolved, or derived from it, holds
     * the registry it was made from. A holder found is destroyed with its own dependents when it is recreated, and
     * those may hold yet another bean through a provider, so the search goes on until it finds no new holder. A bean
     * whose recreation would destroy the running application is one of them too: the context refuses to recreate it,
     * and counts the refusal for the development runtime. A holder comes after the holder it was found through.
     *
     * @param graph The dependency graph
     * @param registries The registries about to be recreated
     * @return The holders, in the order they were found
     */
    private List<Object> lazyHolders(BeanDependencyGraph graph, Collection<BeanRegistration<SerdeRegistry>> registries) {
        Set<BeanDefinition<?>> destroyed = Collections.newSetFromMap(new IdentityHashMap<>());
        for (BeanRegistration<SerdeRegistry> registry : registries) {
            destroyed.add(registry.getBeanDefinition());
            destroyed.addAll(graph.transitiveDependentsOf(registry));
        }
        List<BeanRegistration<?>> singletons = new ArrayList<>(beanContext.getActiveBeanRegistrations(Object.class));
        List<Object> holders = new ArrayList<>();
        boolean found = true;
        while (found) {
            found = false;
            for (BeanRegistration<?> registration : singletons) {
                if (destroyed.contains(registration.getBeanDefinition()) || containsInstance(holders, registration.bean())) {
                    continue;
                }
                for (BeanDependencyGraph.BeanDependency dependency : graph.dependenciesOf(registration)) {
                    if (dependency.lazy() && destroyed.contains(dependency.dependency())) {
                        holders.add(registration.bean());
                        destroyed.add(registration.getBeanDefinition());
                        destroyed.addAll(graph.transitiveDependentsOf(registration));
                        found = true;
                        break;
                    }
                }
            }
        }
        return holders;
    }

    private static boolean containsInstance(List<Object> beans, Object bean) {
        for (Object candidate : beans) {
            if (candidate == bean) {
                return true;
            }
        }
        return false;
    }
}
