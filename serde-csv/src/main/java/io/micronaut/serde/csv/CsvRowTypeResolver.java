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
package io.micronaut.serde.csv;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Optional resolver for the runtime type of a CSV list element, given the raw row data.
 *
 * <p>When an element type declares subtype metadata (e.g. {@code @JsonTypeInfo},
 * {@code @Serdeable.SubTypes}), the CSV mapper resolves the subtype automatically from the
 * discriminator column. This resolver is a companion hook for formats without standard
 * discriminators, or when the type must be inferred from a domain column.</p>
 *
 * @param <T> The declared element type (supertype)
 * @since 3.3.0
 */
@Internal
@FunctionalInterface
public interface CsvRowTypeResolver<T> {

    /**
     * Returns the runtime class for the given row, or {@code null} to fall back to the
     * standard discriminator-based resolution.
     *
     * @param row The raw row data keyed by CSV column names (never {@code null})
     * @param declaredType The declared element type (never {@code null})
     * @return The runtime class, or {@code null} to use the discriminator
     */
    @Nullable
    Class<? extends T> resolve(Map<String, @Nullable String> row, Argument<T> declaredType);

    /**
     * A resolver that always returns {@code null}, delegating to discriminator-based resolution.
     *
     * @param <T> The declared element type
     * @return A no-op resolver
     * @since 3.3.0
     */
    static <T> CsvRowTypeResolver<T> none() {
        return (row, declaredType) -> null;
    }
}
