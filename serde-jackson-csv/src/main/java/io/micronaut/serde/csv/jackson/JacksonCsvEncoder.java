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
import io.micronaut.serde.csv.CsvEncoder;
import io.micronaut.serde.csv.CsvObjectMapper;
import org.jspecify.annotations.Nullable;
import tools.jackson.dataformat.csv.CsvFactory;
import tools.jackson.dataformat.csv.CsvGenerator;
import tools.jackson.dataformat.csv.CsvSchema;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.Charset;
import java.util.List;

@Internal
public class JacksonCsvEncoder extends CsvEncoder {

    private final CsvFactory csvFactory;
    private final OutputStream outputStream;
    private final Charset charset;
    @Nullable
    private volatile List<String> header;
    private volatile boolean headerWritten;
    @Nullable
    private volatile CsvGenerator generator;

    public JacksonCsvEncoder(OutputStream outputStream) {
        this(outputStream, CsvObjectMapper.DEFAULT_CHARSET);
    }

    public JacksonCsvEncoder(OutputStream outputStream, Charset charset) {
        this(outputStream, CsvFactory.builder().build(), charset);
    }

    public JacksonCsvEncoder(OutputStream outputStream, CsvFactory csvFactory) {
        this(outputStream, csvFactory, CsvObjectMapper.DEFAULT_CHARSET);
    }

    public JacksonCsvEncoder(OutputStream outputStream, CsvFactory csvFactory, Charset charset) {
        this.csvFactory = csvFactory;
        this.outputStream = outputStream;
        this.charset = charset;
    }

    @Override
    protected void flushRow() throws IOException {
        List<String> names = columnNames();
        List<@Nullable String> values = columnValues();
        List<String> columns;
        boolean writeHeader;
        synchronized (this) {
            columns = (header == null || header.isEmpty()) ? names : header;
            writeHeader = !headerWritten && header != null && !header.isEmpty();
        }

        CsvGenerator gen = generator;
        if (gen == null) {
            synchronized (this) {
                gen = generator;
                if (gen == null) {
                    gen = createGenerator();
                    generator = gen;
                }
            }
        }

        if (writeHeader) {
            gen.writeStartArray();
            for (String column : columns) {
                gen.writeString(column);
            }
            gen.writeEndArray();
        }

        gen.writeStartArray();
        for (int i = 0; i < names.size(); i++) {
            String value = i < values.size() ? values.get(i) : null;
            if (value == null) {
                gen.writeString(nullValue());
            } else {
                gen.writeString(value);
            }
        }
        gen.writeEndArray();
        gen.flush();

        synchronized (this) {
            headerWritten = true;
        }
    }

    private CsvGenerator createGenerator() throws IOException {
        CsvSchema schema = CsvSchema.builder()
            .setUseHeader(false)
            .setColumnSeparator(delimiter())
            .setQuoteChar(quoteChar())
            .setEscapeChar(escapeChar())
            .setLineSeparator(lineSeparator())
            .setNullValue(nullValue())
            .build();
        OutputStreamWriter writer = new OutputStreamWriter(outputStream, charset);
        return (CsvGenerator) csvFactory.createGenerator(
            JacksonCsvFormats.writeContext(schema, csvFactory), writer);
    }

    @Override
    public void writeHeader(List<String> header) {
        this.header = List.copyOf(header);
    }

    @Override
    public void close() throws IOException {
        CsvGenerator gen = generator;
        if (gen != null) {
            gen.close();
        } else {
            outputStream.close();
        }
    }
}
