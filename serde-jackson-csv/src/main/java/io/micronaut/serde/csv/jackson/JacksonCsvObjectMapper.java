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
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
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
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

@Singleton
@Secondary
@Internal
public class JacksonCsvObjectMapper extends CsvObjectMapper {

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
    protected io.micronaut.serde.Encoder newEncoder(OutputStream outputStream, Charset charset) {
        return new JacksonCsvEncoder(outputStream, charset);
    }

    @Override
    protected io.micronaut.serde.Decoder newDecoder(InputStream inputStream, Charset charset) {
        return new JacksonCsvDecoder(inputStream, charset);
    }

    @Override
    protected String encodeCsvLine(CsvFormatConfig format, List<@Nullable String> cells) throws IOException {
        CsvSchema schema = JacksonCsvFormats.lineSchema(format);
        CsvFactory factory = CsvFactory.builder()
            .configure(CsvWriteFeature.STRICT_CHECK_FOR_QUOTING, true)
            .build();
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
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
    }

    @Override
    protected List<@Nullable String> decodeCsvLine(CsvFormatConfig format, String line) {
        if (line.isEmpty()) {
            return List.of();
        }
        CsvSchema schema = JacksonCsvFormats.lineSchema(format);
        CsvFactory factory = CsvFactory.builder()
            .configure(CsvReadFeature.SKIP_EMPTY_LINES, format.skipEmptyLines())
            .configure(CsvReadFeature.ALLOW_COMMENTS, format.allowComments())
            .configure(CsvReadFeature.TRIM_SPACES, format.trim())
            .build();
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
