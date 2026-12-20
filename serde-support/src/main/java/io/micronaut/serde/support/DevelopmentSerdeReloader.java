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
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.WatchableBeanContext;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.context.reload.ClassChange;
import io.micronaut.context.reload.ClassChangeEvent;
import io.micronaut.context.reload.ReloadStrategy;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospectionReference;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.EnumBeanIntrospection;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback;
import io.micronaut.serde.util.GeneratedSerdeEnumUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.HashSet;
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
                if (change.strategy() != ReloadStrategy.RESTART) {
                    invalidateEnumLookups(change);
                }
                if (affectsSerdes(change)) {
                    rebuild("serializable classes changed");
                }
            });
            reconcile();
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
        Set<String> changed = new HashSet<>();
        for (ClassChange classChange : change.changes()) {
            changed.add(classChange.className());
        }
        // the loader of the new generation sees the application's introspections, which the shared introspector, read
        // through the reloading thread's loader, may not
        BeanIntrospector introspector = BeanIntrospector.forClassLoader(change.newLoader());
        for (BeanIntrospection<Object> introspection : introspector.findIntrospections(
            reference -> isChanged(reference, changed) && reference.isPresent())) {
            if (introspection instanceof EnumBeanIntrospection<?>) {
                GeneratedSerdeEnumUtil.invalidate(introspection.getBeanType());
            }
        }
    }

    /**
     * @param reference A reference to an introspection
     * @param changed The names of the changed classes
     * @return Whether the introspection, a generated class that is its own reference, wherever an import or a mixin
     * put it and however it named it, changed, or the type it is of did
     */
    private static boolean isChanged(BeanIntrospectionReference<?> reference, Set<String> changed) {
        return changed.contains(reference.getClass().getName()) || changed.contains(reference.getName());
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
        } catch (ClassNotFoundException | LinkageError e) {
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
        Collection<BeanRegistration<SerdeRegistry>> registries = beanContext.getActiveBeanRegistrations(SerdeRegistry.class);
        if (registries.isEmpty()) {
            return;
        }
        LOG.debug("Rebuilding the serde registry: {}", reason);
        for (BeanRegistration<SerdeRegistry> registry : registries) {
            if (!context.recreate(registry.bean())) {
                // no dependency graph, or a registry registered at runtime: kept, and read again after a restart
                LOG.debug("Serde registry {} not rebuilt: the context cannot recreate it and its dependents", registry.getBeanDefinition());
            }
        }
    }
}
