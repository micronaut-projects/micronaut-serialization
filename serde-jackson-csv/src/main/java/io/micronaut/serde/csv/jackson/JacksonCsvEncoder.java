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
import io.micronaut.serde.csv.encoder.CsvEncoder;
import io.micronaut.serde.csv.CsvObjectMapper;
import org.jspecify.annotations.Nullable;
import tools.jackson.dataformat.csv.CsvFactory;
import tools.jackson.dataformat.csv.CsvGenerator;
import tools.jackson.dataformat.csv.CsvSchema;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.util.List;

/**
 * CSV encoder writing rows with the Jackson CSV streaming generator.
 */
@Internal
public class JacksonCsvEncoder extends CsvEncoder {

    private final CsvFactory csvFactory;
    @Nullable
    private final OutputStream outputStream;
    @Nullable
    private final Writer writer;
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
        this.writer = null;
        this.charset = charset;
    }

    public JacksonCsvEncoder(Writer writer) {
        this.csvFactory = CsvFactory.builder().build();
        this.outputStream = null;
        this.writer = writer;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
    }

    public JacksonCsvEncoder(Writer writer, CsvFactory csvFactory) {
        this.csvFactory = csvFactory;
        this.outputStream = null;
        this.writer = writer;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
    }

    @Override
    public void addColumn(String key, @Nullable Object value) throws java.io.IOException {
        super.addColumn(key, value);
    }

    @Override
    protected void flushRow() {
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

        // The explicit header, when set, is written once before the first row.
        // Mark it written immediately so a failed data-row flush cannot duplicate it.
        if (header != null && !header.isEmpty() && !headerWritten) {
            gen.writeStartArray();
            for (String column : header) {
                gen.writeString(column);
            }
            gen.writeEndArray();
            headerWritten = true;
        }

        gen.writeStartArray();
        List<@Nullable Object> values = projectedValues();
        for (int i = 0; i < values.size(); i++) {
            writeCell(gen, values.get(i));
        }
        gen.writeEndArray();
        gen.flush();
    }

    /**
     * Writes a single cell value to the generator using a typed write whenever the Jackson
     * CSV generator supports it, avoiding the per-cell {@link String} allocation that
     * {@code writeString(String.valueOf(...))} would otherwise require. Nulls are rendered
     * using the configured null value.
     */
    private void writeCell(CsvGenerator gen, @Nullable Object value) {
        switch (value) {
            case null -> gen.writeString(nullValue());
            case String s -> gen.writeString(s);
            case Integer i -> gen.writeNumber(i);
            case Long l -> gen.writeNumber(l);
            case Double d -> gen.writeNumber(d);
            case Float f -> gen.writeNumber(f);
            case Boolean b -> gen.writeBoolean(b);
            case Short s -> gen.writeNumber(s.intValue());
            case Byte b -> gen.writeNumber(b.intValue());
            case Character c -> gen.writeString(String.valueOf(c));
            case BigInteger bi -> gen.writeString(bi.toString());
            case BigDecimal bd -> gen.writeString(bd.toString());
            default -> gen.writeString(String.valueOf(value));
        }
    }

    private CsvGenerator createGenerator() {
        CsvSchema schema = CsvSchema.builder()
            .setUseHeader(false)
            .setColumnSeparator(delimiter())
            .setQuoteChar(quoteChar())
            .setEscapeChar(escapeChar())
            .setLineSeparator(lineSeparator())
            .setNullValue(nullValue())
            .build();
        if (writer != null) {
            return (CsvGenerator) csvFactory.createGenerator(
                JacksonCsvFormats.writeContext(schema, csvFactory), writer);
        }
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
            // No rows were written; emit pending header if present and not yet written
            if (header != null && !header.isEmpty() && !headerWritten) {
                gen = createGenerator();
                gen.writeStartArray();
                for (String column : header) {
                    gen.writeString(column);
                }
                gen.writeEndArray();
                gen.flush();
                gen.close();
            } else if (outputStream != null) {
                outputStream.close();
            }
        }
    }
}
