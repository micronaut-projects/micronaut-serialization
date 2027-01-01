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
package io.micronaut.serde.support.watch;

import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.context.annotation.Requires;
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * A factory of a prototype pre-instantiate callback that counts the callbacks it creates.
 */
@Factory
@Requires(property = "serde.watch.prototype-callback")
public class PrototypeCallbackFactory {

    /**
     * The callbacks created.
     */
    public static final AtomicInteger CREATED = new AtomicInteger();

    /**
     * @return A new callback
     */
    @Prototype
    SerdeDeserializationPreInstantiateCallback callback() {
        CREATED.incrementAndGet();
        return (introspection, arguments) -> { };
    }
}
