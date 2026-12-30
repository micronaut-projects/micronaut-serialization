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

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.RuntimeBeanDefinition;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Order;
import io.micronaut.core.order.Ordered;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.qualifiers.PrimaryQualifier;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.support.watch.WatchedValue;

/**
 * An eager bean, created before the development reloader, that resolves the serde registry and then registers a
 * serializer: the registry misses it, and the first batch of the reloader's watch carries it rather than a change.
 */
@Context
@Order(Ordered.HIGHEST_PRECEDENCE)
@Requires(property = "serde.watch.eager")
public class EagerSerializerRegistrar {

    static volatile boolean registryActiveBeforeReloader;

    public EagerSerializerRegistrar(ApplicationContext context) {
        context.getBean(SerdeRegistry.class);
        registryActiveBeforeReloader = context.getActiveBeanRegistrations(DevelopmentSerdeReloader.class).isEmpty()
            && !context.getActiveBeanRegistrations(SerdeRegistry.class).isEmpty();
        Serializer<WatchedValue> serializer = (encoder, encoderContext, type, value) -> encoder.encodeString("eager");
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(Serializer.class, () -> serializer)
            .typeArguments(Argument.of(WatchedValue.class))
            .qualifier(PrimaryQualifier.INSTANCE)
            .build());
    }
}
