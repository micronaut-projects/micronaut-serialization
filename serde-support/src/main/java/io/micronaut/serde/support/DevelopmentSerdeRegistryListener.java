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

import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.core.annotation.Internal;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * In development mode, replaces a serde registry that is out of date as soon as it is created: one that a definition
 * registered while it was being built, such as a primary pre-instantiate callback, makes stale before the context holds
 * it, when no watch can rebuild it yet. The registry is built again from the current definitions, before anything
 * receives it. Only the registry's creation is concerned: nothing runs once it is created, and outside development
 * mode the listener does not exist.
 */
@Internal
@Singleton
@DevelopmentActive
final class DevelopmentSerdeRegistryListener implements BeanCreatedEventListener<DefaultSerdeRegistry> {

    private static final Logger LOG = LoggerFactory.getLogger(DevelopmentSerdeRegistryListener.class);
    /**
     * How many times a registry is built again while definitions keep changing under it, before the last one is kept.
     */
    private static final int MAX_REBUILDS = 3;

    @Override
    public DefaultSerdeRegistry onCreated(BeanCreatedEvent<DefaultSerdeRegistry> event) {
        DefaultSerdeRegistry registry = event.getBean();
        // a subclass is built by its own definition, which a copy of the default registry would not replace
        if (registry.getClass() != DefaultSerdeRegistry.class) {
            return registry;
        }
        for (int rebuilds = 0; rebuilds < MAX_REBUILDS && !registry.isBuiltFromCurrentDefinitions(); rebuilds++) {
            LOG.debug("Rebuilding a serde registry that definitions registered while it was created made stale");
            registry = (DefaultSerdeRegistry) registry.cloneWithConfiguration(null, null, null);
        }
        return registry;
    }
}
