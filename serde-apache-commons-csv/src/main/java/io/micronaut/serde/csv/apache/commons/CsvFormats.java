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
package io.micronaut.serde.csv.apache.commons;

import io.micronaut.core.annotation.Internal;
import io.micronaut.serde.csv.error.CsvException;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.QuoteMode;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.StringWriter;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pre-configured {@link CSVFormat} instances used by the CSV serde.
 * @since 3.2.5
 */
@Internal
public final class CsvFormats {

    /**
     * Default format with a header row, skipped on read and empty string nulls.
     */
    public static final CSVFormat DEFAULT = CSVFormat.DEFAULT
        .builder()
        .setIgnoreEmptyLines(true)
        .setHeader()
        .setSkipHeaderRecord(true)
        .setNullString("")
        .get();

    /**
     * Cache of parser formats built by {@link #parseLineFormat(CsvFormatConfig)}: single
     * inline record parsing with no header handling and empty lines preserved
     * ({@code ignoreEmptyLines=false}).
     */
    private static final ConcurrentHashMap<IdentityKey, CSVFormat> PARSE_LINE_CACHE = new ConcurrentHashMap<>();

    /**
     * Cache of printer formats built by {@link #format(CsvFormatConfig, boolean)}:
     * encoding records, optionally with a header row.
     */
    private static final ConcurrentHashMap<FormatKey, CSVFormat> FORMAT_CACHE = new ConcurrentHashMap<>();

    /**
     * Reused StringWriter for inline line encoding to avoid allocation per inline cell.
     */
    private static final ThreadLocal<StringWriter> LINE_WRITER = ThreadLocal.withInitial(() -> new StringWriter(256));

    private CsvFormats() {
    }

    /**
     * Encodes a single record without a header.
     *
     * @param config The resolved CSV format
     * @param values The record values
     * @return The encoded record without the trailing line separator
     * @throws CsvException If the record cannot be encoded
     */
    public static String encodeLine(CsvFormatConfig config, Iterable<? extends @Nullable String> values) throws CsvException {
        StringWriter writer = LINE_WRITER.get();
        // Reset and ensure capacity
        writer.getBuffer().setLength(0);
        CSVFormat printerFormat = format(config, false);
        try (CSVPrinter printer = new CSVPrinter(writer, printerFormat)) {
            printer.printRecord(values);
        } catch (IOException e) {
            throw new CsvException("Failed to encode CSV line: " + e.getMessage(), e);
        }
        String encoded = writer.toString();
        String lineSeparator = config.lineSeparator();
        return encoded.endsWith(lineSeparator)
            ? encoded.substring(0, encoded.length() - lineSeparator.length())
            : encoded;
    }

    /**
     * Builds a parser {@link CSVFormat} from a resolved {@link CsvFormatConfig}. The column names
     * are read from the header row when there is one, so cells are bound by the names in the file
     * even if the columns of the format are in a different order.
     *
     * <p>The result is not cached: it is only needed once per document, and the header a caller
     * supplies can make the format specific to that document.</p>
     *
     * @param config The resolved CSV format
     * @return The Apache Commons CSV format
     */
    public static CSVFormat from(CsvFormatConfig config) {
        CSVFormat.Builder builder = apply(config);
        if (config.hasHeader()) {
            builder.setHeader().setSkipHeaderRecord(true);
        }
        return builder.get();
    }

    /**
     * Builds a parser {@link CSVFormat} for a single inline record. Header handling is not
     * applied because an inline record never contains a header.
     *
     * @param config The resolved CSV format
     * @return The Apache Commons CSV format
     */
    public static CSVFormat parseLineFormat(CsvFormatConfig config) {
        return PARSE_LINE_CACHE.computeIfAbsent(new IdentityKey(config), k -> apply(k.config())
            .setIgnoreEmptyLines(false)
            .get());
    }

    /**
     * Builds a printer {@link CSVFormat} from a resolved {@link CsvFormatConfig}.
     *
     * @param config     The resolved CSV format
     * @param withHeader Whether the column header should be attached
     * @return The Apache Commons CSV format
     */
    public static CSVFormat format(CsvFormatConfig config, boolean withHeader) {
        FormatKey key = new FormatKey(new IdentityKey(config), withHeader);
        return FORMAT_CACHE.computeIfAbsent(key, k -> {
            CSVFormat.Builder builder = apply(k.configKey().config());
            if (k.withHeader() && !k.configKey().config().columns().isEmpty()) {
                builder.setHeader(k.configKey().config().columns().toArray(new String[0]));
            }
            return builder.get();
        });
    }

    private static CSVFormat.Builder apply(CsvFormatConfig config) {
        CSVFormat.Builder builder = CSVFormat.DEFAULT
            .builder()
            .setDelimiter(config.delimiter())
            .setQuote(config.quote())
            .setEscape(config.escape())
            .setRecordSeparator(config.lineSeparator())
            .setNullString(config.nullValue())
            .setIgnoreEmptyLines(config.skipEmptyLines())
            .setIgnoreSurroundingSpaces(config.trim())
            .setQuoteMode(QuoteMode.MINIMAL);
        if (config.allowComments()) {
            builder.setCommentMarker('#');
        }
        return builder;
    }

    /**
     * Key for {@link #FORMAT_CACHE}: a resolved config plus whether the printer should
     * attach a header row.
     *
     * @param configKey  The key of the config
     * @param withHeader Whether a header row is attached
     */
    private record FormatKey(IdentityKey configKey, boolean withHeader) { }

    /**
     * Identity-based key wrapper for {@link CsvFormatConfig} to avoid structural hash/equals
     * in caches. Configs are canonical per type via {@link CsvIntrospection}, so identity
     * equality is correct and avoids walking 15 components on every lookup.
     *
     * @param config The config compared by identity
     */
    private record IdentityKey(CsvFormatConfig config) {
        @Override
        public int hashCode() {
            return System.identityHashCode(config);
        }

        @Override
        public boolean equals(Object obj) {
            return this == obj || (obj instanceof IdentityKey(
                CsvFormatConfig config1
            ) && this.config == config1);
        }
    }
}
