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
package io.micronaut.serde.csv.jackson;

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
import io.micronaut.serde.csv.error.CsvException;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonToken;
import tools.jackson.dataformat.csv.CsvFactory;
import tools.jackson.dataformat.csv.CsvParser;
import tools.jackson.dataformat.csv.CsvReadFeature;
import tools.jackson.dataformat.csv.CsvSchema;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Internal
public class JacksonCsvDecoder extends AbstractCsvStreamDecoder {

    @Nullable
    private final InputStream inputStream;
    @Nullable
    private final Reader reader;
    private final Charset charset;
    @Nullable
    private final CsvLineDecoder lineDecoder;
    @Nullable
    private volatile CsvParser parser = null;
    @Nullable
    private volatile List<String> columnNames;
    @Nullable
    private volatile Map<String, @Nullable String> currentRowMap;
    @Nullable
    private Class<?> formatType;
    private CsvFormatConfig format = CsvFormatConfig.DEFAULT;
    @Nullable
    private CsvFormatConfig formatOverride;
    private CsvRecordMappings.ColumnMapping columnMapping = CsvRecordMappings.mapping(CsvFormatConfig.DEFAULT);
    private final LimitingStream.RemainingLimits streamLimits;

    public JacksonCsvDecoder(InputStream inputStream) {
        this(inputStream, CsvObjectMapper.DEFAULT_CHARSET, null, LimitingStream.DEFAULT_LIMITS);
    }

    public JacksonCsvDecoder(InputStream inputStream, Charset charset) {
        this(inputStream, charset, null, LimitingStream.DEFAULT_LIMITS);
    }

    public JacksonCsvDecoder(InputStream inputStream, Charset charset, @Nullable CsvLineDecoder lineDecoder) {
        this(inputStream, charset, lineDecoder, LimitingStream.DEFAULT_LIMITS);
    }

    public JacksonCsvDecoder(InputStream inputStream, Charset charset, @Nullable CsvLineDecoder lineDecoder, LimitingStream.RemainingLimits limits) {
        this.inputStream = inputStream;
        this.reader = null;
        this.charset = charset;
        this.lineDecoder = lineDecoder;
        this.streamLimits = limits;
    }

    public JacksonCsvDecoder(Reader reader, @Nullable CsvLineDecoder lineDecoder) {
        this(reader, lineDecoder, LimitingStream.DEFAULT_LIMITS);
    }

    public JacksonCsvDecoder(Reader reader, @Nullable CsvLineDecoder lineDecoder, LimitingStream.RemainingLimits limits) {
        this.inputStream = null;
        this.reader = reader;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
        this.lineDecoder = lineDecoder;
        this.streamLimits = limits;
        // Parser is initialized lazily on first type-dependent call
    }

    public JacksonCsvDecoder(Map<String, @Nullable String> row) {
        this(row, LimitingStream.DEFAULT_LIMITS);
    }

    public JacksonCsvDecoder(Map<String, @Nullable String> row, LimitingStream.RemainingLimits limits) {
        super(row);
        this.inputStream = null;
        this.reader = null;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
        this.lineDecoder = null;
        this.format = CsvFormatConfig.DEFAULT;
        this.columnMapping = CsvRecordMappings.mapping(CsvFormatConfig.DEFAULT);
        this.streamLimits = limits;
    }

    public static JacksonCsvDecoder forRow(Map<String, @Nullable String> row) {
        return new JacksonCsvDecoder(row);
    }

    private void ensureParser(CsvFormatConfig config) {
        if (parser != null || (inputStream == null && reader == null)) {
            return;
        }
        synchronized (this) {
            if (parser != null) {
                return;
            }
            try {
                CsvFactory csvFactory = CsvFactory.builder()
                    .configure(CsvReadFeature.SKIP_EMPTY_LINES, config.skipEmptyLines())
                    .configure(CsvReadFeature.ALLOW_COMMENTS, config.allowComments())
                    .configure(CsvReadFeature.TRIM_SPACES, config.trim())
                    .build();
                CsvSchema schema = JacksonCsvFormats.schema(config, false);
                if (inputStream != null) {
                    parser = (CsvParser) csvFactory.createParser(
                        JacksonCsvFormats.readContext(schema, csvFactory),
                        new InputStreamReader(inputStream, charset));
                } else {
                    parser = (CsvParser) csvFactory.createParser(
                        JacksonCsvFormats.readContext(schema, csvFactory), reader);
                }
                if (config.hasHeader()) {
                    columnNames = readHeaderRow();
                    if (columnNames == null && !config.columns().isEmpty()) {
                        columnNames = new ArrayList<>(config.columns());
                    }
                } else if (!config.columns().isEmpty()) {
                    columnNames = new ArrayList<>(config.columns());
                }
                loadNextRow();
            } catch (Exception e) {
                throw new RuntimeException("Failed to parse CSV", e);
            }
        }
    }

    /**
     * Reads the header row from the parser and returns its cell values as column names.
     */
    @Nullable
    private List<String> readHeaderRow() {
        CsvParser p = parser;
        if (p == null) {
            return null;
        }
        JsonToken t = p.nextToken();
        List<String> headers = new ArrayList<>();
        if (t == JsonToken.START_ARRAY) {
            while ((t = p.nextToken()) != null && t != JsonToken.END_ARRAY) {
                headers.add(p.getString());
            }
        } else if (t != null) {
            headers.add(p.getString());
        }
        return headers.isEmpty() ? null : headers;
    }

    /**
     * Reads the next data row from the parser into {@link #currentRowMap}.
     *
     * @return {@code true} if a row was read, {@code false} at end of stream
     * @throws IOException if an I/O error occurs
     */
    private boolean loadNextRow() throws IOException {
        if (parser == null) {
            currentRowMap = null;
            return false;
        }
        JsonToken t = parser.nextToken();
        if (t == null) {
            currentRowMap = null;
            return false;
        }
        List<String> cells = new ArrayList<>();
        if (t == JsonToken.START_ARRAY) {
            while ((t = parser.nextToken()) != null && t != JsonToken.END_ARRAY) {
                cells.add(parser.getString());
            }
        } else {
            cells.add(parser.getString());
            while ((t = parser.nextToken()) != null && t != JsonToken.END_ARRAY) {
                cells.add(parser.getString());
            }
        }
        List<String> cols = columnNames;
        if (cols == null) {
            cols = new ArrayList<>(cells.size());
            for (int i = 0; i < cells.size(); i++) {
                cols.add("c" + i);
            }
            columnNames = cols;
        }
        // Reject rows wider than the parsed header
        if (cells.size() > cols.size()) {
            throw new CsvException("Row has " + cells.size() + " cells but header has only " +
                cols.size() + " columns. Use CsvUnknownColumnPolicy.STRICT to enforce width.");
        }
        Map<String, @Nullable String> row = new LinkedHashMap<>(Math.min(cells.size(), cols.size()));
        for (int i = 0; i < cells.size() && i < cols.size(); i++) {
            row.put(cols.get(i), cells.get(i));
        }
        currentRowMap = row;
        return true;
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
        List<String> names = columnNames;
        return names == null || names.isEmpty() ? List.of() : List.copyOf(names);
    }

    @Override
    public boolean hasNextRow() {
        if (inputStream == null && reader == null && parser == null) {
            return false;
        }
        if (parser == null) {
            // Parser not yet initialized by a type-dependent call; no rows available yet.
            return false;
        }
        return currentRowMap != null || loadNextRowQuietly();
    }

    @Override
    public boolean hasNextRow(Argument<?> type) {
        if (inputStream == null && reader == null && parser == null) {
            return false;
        }
        ensureParser(formatFor(type));
        return currentRowMap != null || loadNextRowQuietly();
    }

    private boolean loadNextRowQuietly() {
        try {
            return loadNextRow();
        } catch (IOException e) {
            throw new RuntimeException("Failed to read next CSV row", e);
        }
    }

    @Override
    public Decoder decodeObject(Argument<?> type) throws IOException {
        if (inputStream == null && reader == null && currentRow != null) {
            return currentRow.decodeObject(type);
        }
        CsvFormatConfig config = formatFor(type);
        ensureParser(config);
        if (currentRowMap == null) {
            loadNextRow();
        }
        Map<String, @Nullable String> record = currentRowMap;
        currentRowMap = null;
        if (record == null) {
            record = new LinkedHashMap<>();
        }
        List<String> columns = headerColumns();
        if (columns.isEmpty()) {
            columns = config.columns();
        }
        Map<String, @Nullable String> row;
        if (columns.isEmpty()) {
            row = record;
        } else {
            row = new LinkedHashMap<>(columns.size());
            for (String column : columns) {
                if (record.containsKey(column)) {
                    row.put(column, record.get(column));
                }
            }
        }
        Map<String, @Nullable String> propertyRow = CsvRecordMappings.toPropertyMap(config, row, columnMapping);
        CsvDecoder rowDecoder = CsvDecoder.forRow(propertyRow, config.nullOnEmpty(), lineDecoder, streamLimits);
        // Don't cache currentRow for Reader-based decoders so each call advances to next row
        if (inputStream != null) {
            currentRow = rowDecoder;
        }
        return rowDecoder.decodeObject(type);
    }

    @Override
    public void close() throws IOException {
        super.close();
        CsvParser p = parser;
        if (p != null) {
            p.close();
        }
    }
}