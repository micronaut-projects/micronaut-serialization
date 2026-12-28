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
package io.micronaut.serde.support.deserializers.collect;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.List;

/**
 * Optional internal decoder capability for decoding a string array directly into a target list.
 *
 * @author Denis Stepanov
 * @since 3.3
 */
@Internal
public interface StringListDecoder {

    /**
     * Optional fast path for decoding an array of nullable strings directly into {@code target}.
     *
     * @param target The target list
     * @param collectionArgument The collection argument for error path reporting
     * @return {@code true} if handled, {@code false} to fall back to standard array iteration
     * @throws IOException If an unrecoverable error occurs
     */
    boolean decodeStringListInto(List<@Nullable String> target, Argument<?> collectionArgument) throws IOException;
}
