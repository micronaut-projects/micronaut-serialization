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
package io.micronaut.serde.util;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.UsedByGeneratedCode;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import org.jspecify.annotations.Nullable;

import java.io.IOException;

/**
 * A serializer generated at build time that also writes the elements of a list of its type. The loop over the elements
 * is generated with what it writes for each of them, so that both are compiled together.
 *
 * @param <T> The type of the elements
 * @since 3.3
 */
@Internal
@UsedByGeneratedCode
public interface GeneratedElementsSerializer<T> {

    /**
     * Writes the elements into an array that is already started, and that the caller finishes.
     *
     * @param encoder     The encoder of the array
     * @param context     The encoder context
     * @param type        The type of the list
     * @param elementType The type of the elements
     * @param values      The list
     * @param elements    What gives the elements of the list, which can be null. It is asked for them once.
     * @throws IOException If an element cannot be read or written. The path of a serialization failure names its index.
     */
    void serializeElements(Encoder encoder,
                           Serializer.EncoderContext context,
                           Argument<? extends Iterable<? extends @Nullable T>> type,
                           Argument<? extends T> elementType,
                           Iterable<? extends @Nullable T> values,
                           Iterable<? extends @Nullable T> elements) throws IOException;
}
