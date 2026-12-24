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
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.csv.annotation.CsvFormat;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Immutable, ordered list of CSV column names that defines the column layout for a list read or write.
 * The header is authoritative for column order and cell count; rows are projected onto these columns.
 *
 * @param columns The ordered column names
 * @param mode    The header mode ({@link CsvFormat.Header#PRESENT}, {@link CsvFormat.Header#ABSENT}, or {@link CsvFormat.Header#INFER})
 * @since 3.3.0
 */
@Internal
public record CsvHeader(List<String> columns, CsvFormat.Header mode) {

    public CsvHeader {
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("CsvHeader columns must be non-empty");
        }
        for (String column : columns) {
            if (column.isBlank()) {
                throw new IllegalArgumentException("CsvHeader column names must be non-blank");
            }
        }
        if (columns.size() != columns.stream().distinct().count()) {
            throw new IllegalArgumentException("CsvHeader column names must be unique");
        }
        columns = List.copyOf(columns);
    }

    /**
     * Creates a header from explicit column names.
     *
     * @param columns The column names in order
     * @return The header
     * @since 3.3.0
     */
    public static CsvHeader of(String... columns) {
        return new CsvHeader(List.of(columns), CsvFormat.Header.PRESENT);
    }

    /**
     * Creates a header from a {@link CsvFormat} annotation's columns and header mode.
     *
     * @param format The CSV format annotation
     * @return The header, or {@code null} if the annotation has no columns
     * @since 3.3.0
     */
    public static @Nullable CsvHeader of(CsvFormat format) {
        String[] configuredColumns = format.columns();
        if (configuredColumns.length == 0) {
            return null;
        }
        return new CsvHeader(List.of(configuredColumns), format.header());
    }

    /**
     * Computes the union of columns from all deserializable subtypes of the declared element type.
     * Uses the registry's {@link SerdeRegistry#getDeserializableSubtypes(Class)} to enumerate
     * {@link io.micronaut.serde.annotation.Serdeable.Deserializable} subtypes, then resolves each
     * subtype's CSV column names via {@link CsvIntrospection#columnsFor(Class)}.
     *
     * <p>The result is cached per {@link Argument} for subsequent calls. If the element type has no
     * deserializable subtypes, the columns are derived from the element type itself.</p>
     *
     * @param elementType The declared element type (may be a supertype with subtypes)
     * @param registry    The serde registry used to enumerate deserializable subtypes
     * @return A header whose columns are the union of all subtype columns in declaration order
     * @since 3.3.0
     */
    public static CsvHeader forType(Argument<?> elementType, SerdeRegistry registry) {
        CsvMetadataRegistry meta = CsvMetadataRegistry.instance();
        if (meta != null) {
            return meta.headerFor(elementType, registry);
        }
        return CsvMetadataRegistry.computeHeader(elementType, registry);
    }

    /**
     * Returns the header mode as a boolean indicating whether a header row should be emitted when writing.
     *
     * @return {@code true} when a header row should be written
     * @since 3.3.0
     */
    public boolean writeHeader() {
        return mode == CsvFormat.Header.PRESENT;
    }
}
