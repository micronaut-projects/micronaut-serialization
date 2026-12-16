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
import io.micronaut.serde.csv.encoder.CsvEncoder;
import io.micronaut.serde.csv.CsvObjectMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.util.List;

/**
 * Apache Commons CSV based {@link CsvEncoder} implementation. Writes CSV records using a
 * {@link CSVPrinter} backed by an {@link OutputStream}.
 */
@Internal
public class CommonsCsvEncoder extends CsvEncoder {

    @Nullable
    private volatile CSVPrinter printer;
    @Nullable
    private final List<String> header;
    @Nullable
    private final OutputStream outputStream;
    @Nullable
    private final Writer writer;
    private final Charset charset;
    private volatile boolean headerWritten;

    public CommonsCsvEncoder(OutputStream outputStream, @Nullable List<String> header) {
        this(outputStream, header, CsvObjectMapper.DEFAULT_CHARSET);
    }

    public CommonsCsvEncoder(OutputStream outputStream, @Nullable List<String> header, Charset charset) {
        this.outputStream = outputStream;
        this.writer = null;
        this.header = header;
        this.charset = charset;
    }

    public CommonsCsvEncoder(Writer writer) {
        this.outputStream = null;
        this.writer = writer;
        this.header = null;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
    }

    public CommonsCsvEncoder(Writer writer, @Nullable List<String> header) {
        this.outputStream = null;
        this.writer = writer;
        this.header = header;
        this.charset = CsvObjectMapper.DEFAULT_CHARSET;
    }

    // Commons CSV needs String cells; storing them directly avoids both boxing the primitive
    // (which the base CsvEncoder does) and CSVPrinter's internal toString() call on every flush.
    @Override
    public void encodeString(String value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeBoolean(boolean value) throws IOException {
        addColumn(currentKey, Boolean.toString(value));
    }

    @Override
    public void encodeByte(byte value) throws IOException {
        addColumn(currentKey, Byte.toString(value));
    }

    @Override
    public void encodeShort(short value) throws IOException {
        addColumn(currentKey, Short.toString(value));
    }

    @Override
    public void encodeChar(char value) throws IOException {
        addColumn(currentKey, Character.toString(value));
    }

    @Override
    public void encodeInt(int value) throws IOException {
        addColumn(currentKey, Integer.toString(value));
    }

    @Override
    public void encodeLong(long value) throws IOException {
        addColumn(currentKey, Long.toString(value));
    }

    @Override
    public void encodeFloat(float value) throws IOException {
        addColumn(currentKey, Float.toString(value));
    }

    @Override
    public void encodeDouble(double value) throws IOException {
        addColumn(currentKey, Double.toString(value));
    }

    @Override
    public void encodeBigInteger(BigInteger value) throws IOException {
        addColumn(currentKey, value.toString());
    }

    @Override
    public void encodeBigDecimal(BigDecimal value) throws IOException {
        addColumn(currentKey, value.toString());
    }

    private CSVPrinter printer() throws IOException {
        CSVPrinter p = printer;
        if (p == null) {
            synchronized (this) {
                p = printer;
                if (p == null) {
                    CSVFormat format = CSVFormat.DEFAULT.builder()
                        .setDelimiter(delimiter())
                        .setQuote(quoteChar())
                        .setEscape(escapeChar())
                        .setRecordSeparator(lineSeparator())
                        .setNullString(nullValue())
                        .get();
                    if (writer != null) {
                        p = new CSVPrinter(writer, format);
                    } else {
                        p = new CSVPrinter(new OutputStreamWriter(outputStream, charset), format);
                    }
                    if (header != null && !header.isEmpty()) {
                        p.printRecord((Object[]) header.toArray(new String[0]));
                    }
                    this.printer = p;
                    this.headerWritten = header != null && !header.isEmpty();
                }
            }
        }
        return p;
    }

    @Override
    public void writeHeader(List<String> header) throws IOException {
        if (!headerWritten && !header.isEmpty()) {
            synchronized (this) {
                if (!headerWritten && !header.isEmpty()) {
                    // Print the header without closing the printer: closing it would close the
                    // underlying OutputStreamWriter/outputStream, making subsequent flushRow()
                    // writes fail with "Stream closed". The printer (and stream) are closed by
                    // close() once all rows have been written.
                    printer().printRecord((Object[]) header.toArray(new String[0]));
                    headerWritten = true;
                }
            }
        }
    }

    @Override
    protected void flushRow() throws IOException {
        printer().printRecord(projectedValues());
    }

    @Override
    public void close() throws IOException {
        CSVPrinter p;
        synchronized (this) {
            p = printer;
        }
        if (p != null) {
            p.close();
        } else {
            // No rows were written; emit pending header if present and not yet written
            if (header != null && !header.isEmpty() && !headerWritten) {
                CSVFormat format = CSVFormat.DEFAULT.builder()
                    .setDelimiter(delimiter())
                    .setQuote(quoteChar())
                    .setEscape(escapeChar())
                    .setRecordSeparator(lineSeparator())
                    .setNullString(nullValue())
                    .get();
                if (writer != null) {
                    p = new CSVPrinter(writer, format);
                } else {
                    p = new CSVPrinter(new OutputStreamWriter(outputStream, charset), format);
                }
                p.printRecord((Object[]) header.toArray(new String[0]));
                p.flush();
                p.close();
            }
        }
    }
}
