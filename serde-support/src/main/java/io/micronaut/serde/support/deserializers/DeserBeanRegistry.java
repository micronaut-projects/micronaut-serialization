/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.serde.support.deserializers;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.exceptions.SerdeException;

import java.util.Map;

@Internal
interface DeserBeanRegistry {
    <T> DeserBean<T> getDeserializableBean(Argument<T> type,
                                           @Nullable Map<String, Argument<?>> typeArguments,
                                           Deserializer.DecoderContext decoderContext) throws SerdeException;

    /**
     * Returns an existing {@link DeserBean} or creates one without initializing its property deserializers yet.
     * Used during {@link DeserBean} construction (subtypes and unwrapped beans) so structural metadata such as
     * property keys is available before recursive property initialization begins.
     *
     * @param type           The bean argument
     * @param typeArguments  Optional resolved type arguments
     * @param decoderContext The decoder context
     * @param <T>            The bean type
     * @return The existing or newly constructed bean
     * @throws SerdeException If the bean metadata cannot be created
     */
    default <T> DeserBean<T> getOrCreateDeserializableBean(Argument<T> type,
                                                           @Nullable Map<String, Argument<?>> typeArguments,
                                                           Deserializer.DecoderContext decoderContext) throws SerdeException {
        return getDeserializableBean(type, typeArguments, decoderContext);
    }

}
