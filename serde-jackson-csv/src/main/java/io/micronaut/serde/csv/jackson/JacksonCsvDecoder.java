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
import io.micronaut.serde.csv.AbstractCsvStreamDecoder;
import io.micronaut.serde.csv.CsvDecoder;
import io.micronaut.serde.csv.CsvObjectMapper;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import io.micronaut.serde.csv.mapper.CsvRecordMappings;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonToken;
import tools.jackson.dataformat.csv.CsvFactory;
import tools.jackson.dataformat.csv.CsvParser;
import tools.jackson.dataformat.csv.CsvReadFeature;
import tools.jackson.dataformat.csv.CsvSchema;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Internal
public class JacksonCsvDecoder extends AbstractCsvStreamDecoder {

    @Nullable
    private final InputStream inputStream;
    private final Charset charset;
    @Nullable
    private volatile CsvParser parser = null;
    @Nullable
    private volatile List<String> columnNames;
    @Nullable
    private volatile Map<String, @Nullable String> currentRowMap;

    public JacksonCsvDecoder(InputStream inputStream) {
        this(inputStream, CsvObjectMapper.DEFAULT_CHARSET);
    }

    public JacksonCsvDecoder(InputStream inputStream, Charset charset) {
        this.inputStream = inputStream;
        this.charset = charset;
    }

    public JacksonCsvDecoder(Map<String, @Nullable String> row) {
        super(row);
        this.inputStream = null;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
    }

    public static JacksonCsvDecoder forRow(Map<String, @Nullable String> row) {
        return new JacksonCsvDecoder(row);
    }

    private void ensureParser(CsvFormatConfig config) {
        if (parser != null || inputStream == null) {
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
                parser = (CsvParser) csvFactory.createParser(
                    JacksonCsvFormats.readContext(schema, csvFactory),
                    new InputStreamReader(inputStream, charset));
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
                cells.add(parser.getText());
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
        Map<String, @Nullable String> row = new LinkedHashMap<>(Math.min(cells.size(), cols.size()));
        for (int i = 0; i < cells.size() && i < cols.size(); i++) {
            row.put(cols.get(i), cells.get(i));
        }
        currentRowMap = row;
        return true;
    }

    @Override
    public boolean hasNextRow() {
        if (inputStream == null) {
            return false;
        }
        ensureParser(CsvFormatConfig.DEFAULT);
        return currentRowMap != null || loadNextRowQuietly();
    }

    @Override
    public boolean hasNextRow(Argument<?> type) {
        if (inputStream == null) {
            return false;
        }
        ensureParser(CsvIntrospection.formatFor(type.getType()));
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
        if (inputStream == null && currentRow != null) {
            return currentRow.decodeObject(type);
        }
        CsvFormatConfig config = CsvIntrospection.formatFor(type.getType());
        ensureParser(config);
        if (currentRowMap == null) {
            loadNextRow();
        }
        Map<String, @Nullable String> record = currentRowMap;
        currentRowMap = null;
        if (record == null) {
            record = new LinkedHashMap<>();
        }
        List<String> columns = config.columns().isEmpty()
            ? CsvIntrospection.columnsFor(type.getType())
            : config.columns();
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
        Map<String, @Nullable String> propertyRow = CsvRecordMappings.toPropertyMap(config, row, CsvRecordMappings.mapping(config));
        CsvDecoder rowDecoder = CsvDecoder.forRow(propertyRow, config.nullOnEmpty());
        if (inputStream == null) {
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
