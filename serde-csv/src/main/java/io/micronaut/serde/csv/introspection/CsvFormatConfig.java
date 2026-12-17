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
package io.micronaut.serde.csv.introspection;

import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.serde.csv.annotation.CsvFormat;

import java.util.List;

/**
 * Immutable, backend independent CSV format resolved from a bean's
 * {@link io.micronaut.core.beans.BeanIntrospection} metadata.
 *
 * @param configured      Whether the type carried an explicit {@link CsvFormat} annotation
 * @param header          The header mode
 * @param explicitColumns Whether the columns were explicitly configured through an annotation
 * @param columns         The ordered CSV column names
 * @param propertyNames   The serialized bean property names aligned with {@code columns}
 * @param delimiter       The column delimiter
 * @param quote           The quote character
 * @param escape          The escape character
 * @param lineSeparator   The line separator
 * @param nullValue       The value representing {@code null}
 * @param nullOnEmpty     Whether empty or missing column values are deserialized as {@code null}
 * @param allowComments  Whether lines starting with {@code #} are treated as comments while reading
 * @param skipEmptyLines  Whether empty lines are skipped while reading
 * @param trim            Whether column values are trimmed
 * @param shape           The record shape constraint
 * @since 3.2.5
 */
public record CsvFormatConfig(
    boolean configured,
    CsvFormat.Header header,
    boolean explicitColumns,
    List<String> columns,
    List<String> propertyNames,
    char delimiter,
    char quote,
    char escape,
    String lineSeparator,
    String nullValue,
    boolean nullOnEmpty,
    boolean allowComments,
    boolean skipEmptyLines,
    boolean trim,
    CsvFormat.Shape shape
) {

    /**
     * The default format used when a type has no CSV annotations.
     */
    public static final CsvFormatConfig DEFAULT = new CsvFormatConfig(
        false,
        CsvFormat.Header.INFER,
        false,
        List.of(),
        List.of(),
        ',',
        '"',
        '"',
        "\n",
        "",
        true,
        false,
        true,
        false,
        CsvFormat.Shape.INFER
    );

    /**
     * Creates a config, defensively copying the columns.
     */
    public CsvFormatConfig {
        columns = List.copyOf(columns);
        propertyNames = List.copyOf(propertyNames);
    }

    /**
     * Creates a CSV format configuration from a {@link CsvFormat} annotation value and a base format.
     *
     * @param format The CSV format annotation value
     * @param base   The base format configuration
     * @return The resolved format configuration
     */
    public static CsvFormatConfig of(AnnotationValue<CsvFormat> format, CsvFormatConfig base) {
        String[] configuredColumns = format.stringValues("columns");
        List<String> columns = configuredColumns.length > 0 ? List.of(configuredColumns) : base.columns();
        List<String> propertyNames = configuredColumns.length > 0 ? columns : base.propertyNames();
        return new CsvFormatConfig(
            true,
            format.enumValue("header", CsvFormat.Header.class).orElse(CsvFormat.Header.INFER),
            configuredColumns.length > 0,
            columns,
            propertyNames,
            format.contains("delimiter") ? format.charValue("delimiter").orElse(base.delimiter()) : base.delimiter(),
            format.contains("quote") ? format.charValue("quote").orElse(base.quote()) : base.quote(),
            format.contains("escape") ? format.charValue("escape").orElse(base.escape()) : base.escape(),
            format.contains("lineSeparator") ? format.stringValue("lineSeparator").orElse(base.lineSeparator()) : base.lineSeparator(),
            format.contains("nullValue") ? format.stringValue("nullValue").orElse(base.nullValue()) : base.nullValue(),
            format.contains("nullOnEmpty") ? format.booleanValue("nullOnEmpty").orElse(base.nullOnEmpty()) : base.nullOnEmpty(),
            format.contains("allowComments") ? format.booleanValue("allowComments").orElse(base.allowComments()) : base.allowComments(),
            format.contains("skipEmptyLines") ? format.booleanValue("skipEmptyLines").orElse(base.skipEmptyLines()) : base.skipEmptyLines(),
            format.contains("trim") ? format.booleanValue("trim").orElse(base.trim()) : base.trim(),
            format.contains("shape") ? format.enumValue("shape", CsvFormat.Shape.class).orElse(base.shape()) : base.shape()
        );
    }

    /**
     * Checks whether the format uses a header row for reading.
     *
     * @return Whether the format uses a header row for reading
     */
    public boolean hasHeader() {
        return header != CsvFormat.Header.ABSENT;
    }

    /**
     * Checks whether a header row should be emitted when writing.
     *
     * @return Whether a header row should be emitted when writing
     */
    public boolean writeHeader() {
        return header == CsvFormat.Header.PRESENT || (explicitColumns && header != CsvFormat.Header.ABSENT);
    }

    /**
     * Returns a copy of this config with the given resolved columns and explicit-columns flag.
     *
     * @param explicit Whether the columns were explicitly configured
     * @param columns  The resolved columns
     * @return The new config
     */
    public CsvFormatConfig withColumns(boolean explicit, List<String> columns) {
        return withColumns(explicit, columns, columns);
    }

    /**
     * Returns a copy of this config with the given resolved columns and property names.
     *
     * @param explicit      Whether the columns were explicitly configured
     * @param columns       The resolved CSV column names
     * @param propertyNames The serialized bean property names aligned with {@code columns}
     * @return The new config
     */
    public CsvFormatConfig withColumns(boolean explicit, List<String> columns, List<String> propertyNames) {
        return new CsvFormatConfig(
            configured,
            header,
            explicit,
            columns,
            propertyNames,
            delimiter,
            quote,
            escape,
            lineSeparator,
            nullValue,
            nullOnEmpty,
            allowComments,
            skipEmptyLines,
            trim,
            shape
        );
    }

    /**
     * Returns a copy of this config with the given header mode.
     *
     * @param header The new header mode
     * @return The new config
     */
    public CsvFormatConfig withHeader(CsvFormat.Header header) {
        return new CsvFormatConfig(
            configured,
            header,
            explicitColumns,
            columns,
            propertyNames,
            delimiter,
            quote,
            escape,
            lineSeparator,
            nullValue,
            nullOnEmpty,
            allowComments,
            skipEmptyLines,
            trim,
            shape
        );
    }
}
