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
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.exceptions.DisabledBeanException;
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback;
import jakarta.inject.Singleton;

/**
 * A factory of a pre-instantiate callback that disables it when it is created, which leaves the context with no
 * callback.
 */
@Factory
@Requires(property = "serde.watch.disabled-callback")
public class DisabledCallbackFactory {

    /**
     * @return Never: the callback is disabled
     */
    @Singleton
    SerdeDeserializationPreInstantiateCallback callback() {
        throw new DisabledBeanException("disabled");
    }
}
