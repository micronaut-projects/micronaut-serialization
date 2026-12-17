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
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.csv.decoder.AbstractCsvStreamDecoder;
import io.micronaut.serde.csv.decoder.CsvDecoder;
import io.micronaut.serde.csv.decoder.CsvLineDecoder;
import io.micronaut.serde.csv.CsvObjectMapper;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import io.micronaut.serde.csv.mapper.CsvRecordMappings;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.Charset;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Apache Commons CSV implementation of {@link AbstractCsvStreamDecoder}. Parses a CSV
 * input stream into {@link CSVRecord} rows and exposes them as decoder token events.
 */
@Internal
public class CommonsCsvDecoder extends AbstractCsvStreamDecoder {

    @Nullable
    private final InputStream inputStream;
    @Nullable
    private final Reader reader;
    @Nullable
    private final CsvLineDecoder lineDecoder;
    @Nullable
    private volatile CSVParser parser;
    @Nullable
    private volatile CsvFormatConfig parserConfig;
    @Nullable
    private volatile Iterator<CSVRecord> recordIterator;
    private final Charset charset;
    @Nullable
    private Class<?> formatType;
    private CsvFormatConfig format = CsvFormatConfig.DEFAULT;
    @Nullable
    private CsvFormatConfig formatOverride;
    private CsvRecordMappings.ColumnMapping columnMapping = CsvRecordMappings.mapping(CsvFormatConfig.DEFAULT);
    private final LimitingStream.RemainingLimits streamLimits;

    public CommonsCsvDecoder(InputStream inputStream) {
        this(inputStream, CsvObjectMapper.DEFAULT_CHARSET, null, LimitingStream.DEFAULT_LIMITS);
    }

    public CommonsCsvDecoder(InputStream inputStream, Charset charset) {
        this(inputStream, charset, null, LimitingStream.DEFAULT_LIMITS);
    }

    public CommonsCsvDecoder(InputStream inputStream, Charset charset, @Nullable CsvLineDecoder lineDecoder) {
        this(inputStream, charset, lineDecoder, LimitingStream.DEFAULT_LIMITS);
    }

    public CommonsCsvDecoder(InputStream inputStream, Charset charset, @Nullable CsvLineDecoder lineDecoder, LimitingStream.RemainingLimits limits) {
        this.inputStream = inputStream;
        this.reader = null;
        this.charset = charset;
        this.lineDecoder = lineDecoder;
        this.streamLimits = limits;
    }

    public CommonsCsvDecoder(Reader reader, @Nullable CsvLineDecoder lineDecoder) {
        this(reader, lineDecoder, LimitingStream.DEFAULT_LIMITS);
    }

    public CommonsCsvDecoder(Reader reader, @Nullable CsvLineDecoder lineDecoder, LimitingStream.RemainingLimits limits) {
        this.inputStream = null;
        this.reader = reader;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
        this.lineDecoder = lineDecoder;
        this.streamLimits = limits;
        // Parser is initialized lazily on first type-dependent call
    }

    public CommonsCsvDecoder(Map<String, @Nullable String> row) {
        this(row, LimitingStream.DEFAULT_LIMITS);
    }

    public CommonsCsvDecoder(Map<String, @Nullable String> row, LimitingStream.RemainingLimits limits) {
        super(row);
        this.inputStream = null;
        this.reader = null;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
        this.lineDecoder = null;
        this.streamLimits = limits;
    }

    private void ensureParser(CsvFormatConfig config) {
        if (inputStream == null && reader == null) {
            return;
        }
        CSVParser p = parser;
        CsvFormatConfig cfg = parserConfig;
        if (p != null) {
            // One decoder instance supports only one format. The input stream/reader cannot be
            // rewound, so a config change cannot rebuild the parser.
            if (!Objects.equals(cfg, config)) {
                throw new IllegalStateException("Cannot change CSV format mid-stream. One " +
                    "CommonsCsvDecoder instance supports only one CsvFormatConfig. " +
                    "Create a new decoder for each format.");
            }
            return;
        }
        synchronized (this) {
            p = parser;
            cfg = parserConfig;
            if (p != null) {
                if (!Objects.equals(cfg, config)) {
                    throw new IllegalStateException("Cannot change CSV format mid-stream. " +
                        "One CommonsCsvDecoder instance supports only one CsvFormatConfig. " +
                        "Create a new decoder for each format.");
                }
                return;
            }
            try {
                CSVFormat format = CsvFormats.from(config);
                if (inputStream != null) {
                    parser = format.parse(new InputStreamReader(inputStream, charset));
                } else {
                    parser = format.parse(reader);
                }
                recordIterator = parser.iterator();
                parserConfig = config;
            } catch (IOException e) {
                throw new RuntimeException("Failed to parse CSV", e);
            }
        }
    }

    /**
     * Resolves the CSV format and the column mapping of the element type, reusing the previous
     * resolution while consecutive rows are decoded into the same type. Both values are
     * type-level, so they are computed once per element type rather than once per row.
     *
     * @param type The element type
     * @return The resolved format
     */
    private CsvFormatConfig formatFor(Argument<?> type) {
        if (formatOverride != null) {
            return formatOverride;
        }
        Class<?> rawType = type.getType();
        if (formatType != rawType) {
            CsvFormatConfig resolved = CsvIntrospection.formatFor(rawType);
            format = resolved;
            columnMapping = CsvRecordMappings.mapping(resolved);
            formatType = rawType;
        }
        return format;
    }

    /**
     * Overrides the format used to parse the stream, for example when the caller supplies a
     * header with an ABSENT mode so the first record is not consumed as a header row.
     *
     * @param config The format to use for parsing
     */
    @Override
    public void configureFormat(CsvFormatConfig config) {
        this.formatOverride = config;
    }

    @Override
    public List<String> headerColumns() {
        CSVParser p = parser;
        if (p == null) {
            return List.of();
        }
        try {
            List<String> names = p.getHeaderNames();
            return names == null || names.isEmpty() ? List.of() : List.copyOf(names);
        } catch (IllegalStateException e) {
            return List.of();
        }
    }

    @Override
    public boolean hasNextRow() {
        if (inputStream == null && reader == null && parser == null) {
            return false;
        }
        CSVParser p = parser;
        if (p == null) {
            // Parser not yet initialized by a type-dependent call; no rows available yet.
            return false;
        }
        return recordIterator != null && recordIterator.hasNext();
    }

    @Override
    public boolean hasNextRow(Argument<?> type) {
        if (inputStream == null && reader == null && parser == null) {
            return false;
        }
        ensureParser(formatFor(type));
        return recordIterator != null && recordIterator.hasNext();
    }

    @Override
    public Decoder decodeObject(Argument<?> type) throws IOException {
        if (inputStream == null && reader == null && currentRow != null) {
            return currentRow.decodeObject(type);
        }
        CsvFormatConfig config = formatFor(type);
        ensureParser(config);
        CsvDecoder rowDecoder;
        if (recordIterator == null || !recordIterator.hasNext()) {
            rowDecoder = CsvDecoder.forRow(new LinkedHashMap<>(), config.nullOnEmpty(), lineDecoder, streamLimits);
        } else {
            CSVRecord record = recordIterator.next();
            // Use parsed header names from the file when available for correct binding by name
            List<String> columns = headerColumns();
            if (columns.isEmpty()) {
                columns = config.columns();
            }
            Map<String, @Nullable String> row = CsvRecords.toMap(record, columns);
            Map<String, @Nullable String> propertyRow = CsvRecordMappings.toPropertyMap(config, row, columnMapping);
            rowDecoder = CsvDecoder.forRow(propertyRow, config.nullOnEmpty(), lineDecoder, streamLimits);
        }
        // Each decodeObject call advances the stream and creates a fresh row decoder;
        // do not cache currentRow for stream decoders (single-row Map path uses the
        // constructor-provided currentRow via the fast path above).
        return rowDecoder.decodeObject(type);
    }

    @Override
    public void close() throws IOException {
        super.close();
        if (parser != null) {
            try {
                parser.close();
            } catch (IOException ignored) {
            }
        }
    }
}