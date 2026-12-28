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

import io.micronaut.context.annotation.Secondary;
import io.micronaut.core.annotation.Internal;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.csv.CsvObjectMapper;
import io.micronaut.serde.csv.decoder.CsvStreamDecoder;
import io.micronaut.serde.csv.encoder.CsvEncoder;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonToken;
import tools.jackson.dataformat.csv.CsvFactory;
import tools.jackson.dataformat.csv.CsvGenerator;
import tools.jackson.dataformat.csv.CsvParser;
import tools.jackson.dataformat.csv.CsvReadFeature;
import tools.jackson.dataformat.csv.CsvSchema;
import tools.jackson.dataformat.csv.CsvWriteFeature;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * CSV object mapper backed by the Jackson CSV streaming API.
 */
@Singleton
@Secondary
@Internal
@Named(CsvObjectMapper.CSV_MAPPER_NAME)
public class JacksonCsvObjectMapper extends CsvObjectMapper {

    /**
     * Reused buffer for inline line encoding to avoid a fresh {@link ByteArrayOutputStream}
     * allocation per inline cell.
     */
    private static final ThreadLocal<ByteArrayOutputStream> LINE_BUFFER = ThreadLocal.withInitial(() -> new ByteArrayOutputStream(256));

    /**
     * Cached inline line schemas per format, bound to this mapper bean's lifetime instead of
     * the JVM.
     */
    private final ConcurrentHashMap<CsvFormatConfig, CsvSchema> lineSchemaCache = new ConcurrentHashMap<>();

    /**
     * Cached read {@link CsvFactory} instances per format, used by the inline codec path
     * ({@link #decodeCsvLine}) to avoid building a new factory for every inline cell. Bound to
     * this mapper bean's lifetime instead of the JVM.
     */
    private final ConcurrentHashMap<CsvFormatConfig, CsvFactory> lineReadFactoryCache = new ConcurrentHashMap<>();

    /**
     * Cached write {@link CsvFactory} instances per format, used by the inline codec path
     * ({@link #encodeCsvLine}) to avoid building a new factory for every inline cell. Bound to
     * this mapper bean's lifetime instead of the JVM.
     */
    private final ConcurrentHashMap<CsvFormatConfig, CsvFactory> lineWriteFactoryCache = new ConcurrentHashMap<>();

    public JacksonCsvObjectMapper(SerdeRegistry registry,
                                  @Nullable SerdeConfiguration serdeConfiguration,
                                  @Nullable Class<?> view) {
        super(registry, serdeConfiguration, view);
    }

    @Override
    protected CsvObjectMapper newCsvObjectMapper(SerdeRegistry registry,
                                                 @Nullable SerdeConfiguration configuration,
                                                 @Nullable Class<?> view) {
        return new JacksonCsvObjectMapper(registry, configuration, view);
    }

    @Override
    protected CsvEncoder newEncoder(OutputStream outputStream, Charset charset) {
        return new JacksonCsvEncoder(outputStream, charset);
    }

    @Override
    protected CsvEncoder newEncoder(Writer writer) {
        return new JacksonCsvEncoder(writer);
    }

    @Override
    protected CsvStreamDecoder newDecoder(InputStream inputStream, Charset charset) {
        return new JacksonCsvDecoder(inputStream, charset, this::decodeCsvLine, streamLimits());
    }

    @Override
    protected CsvStreamDecoder newDecoder(java.io.Reader reader) {
        return new JacksonCsvDecoder(reader, this::decodeCsvLine, streamLimits());
    }

    @Override
    protected String encodeCsvLine(CsvFormatConfig format, List<@Nullable String> cells) {
        CsvSchema schema = lineSchema(format);
        CsvFactory factory = lineWriteFactory(format);
        ByteArrayOutputStream baos = LINE_BUFFER.get();
        baos.reset();
        try (CsvGenerator gen = (CsvGenerator) factory.createGenerator(
                JacksonCsvFormats.writeContext(schema, factory), baos)) {
            gen.writeStartArray();
            for (String cell : cells) {
                if (cell == null) {
                    gen.writeNull();
                } else {
                    gen.writeString(cell);
                }
            }
            gen.writeEndArray();
            gen.flush();
        }
        String csv = baos.toString(CsvObjectMapper.DEFAULT_CHARSET);
        return JacksonCsvFormats.stripLineSeparator(csv, format.lineSeparator());
    }

    private CsvSchema lineSchema(CsvFormatConfig config) {
        return lineSchemaCache.computeIfAbsent(config, c -> JacksonCsvFormats.builder(c, false).build());
    }

    private CsvFactory lineReadFactory(CsvFormatConfig config) {
        return lineReadFactoryCache.computeIfAbsent(config, c -> CsvFactory.builder()
            .configure(CsvReadFeature.SKIP_EMPTY_LINES, c.skipEmptyLines())
            .configure(CsvReadFeature.ALLOW_COMMENTS, c.allowComments())
            .configure(CsvReadFeature.TRIM_SPACES, c.trim())
            .build());
    }

    private CsvFactory lineWriteFactory(CsvFormatConfig config) {
        return lineWriteFactoryCache.computeIfAbsent(config, c -> CsvFactory.builder()
            .configure(CsvWriteFeature.STRICT_CHECK_FOR_QUOTING, true)
            .build());
    }

    @Override
    protected List<@Nullable String> decodeCsvLine(CsvFormatConfig format, String line) {
        if (line.isEmpty()) {
            return List.of();
        }
        CsvSchema schema = lineSchema(format);
        CsvFactory factory = lineReadFactory(format);
        try (CsvParser parser = (CsvParser) factory.createParser(
                JacksonCsvFormats.readContext(schema, factory), new StringReader(line))) {
            JsonToken t = parser.nextToken();
            if (t == null) {
                return List.of();
            }
            List<@Nullable String> cells = new ArrayList<>();
            if (t != JsonToken.START_ARRAY) {
                cells.add(parser.getString());
            }
            while ((t = parser.nextToken()) != null && t != JsonToken.END_ARRAY) {
                cells.add(parser.getString());
            }
            return cells;
        }
    }
}
