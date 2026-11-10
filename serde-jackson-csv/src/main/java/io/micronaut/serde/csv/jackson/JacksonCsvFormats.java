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
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import tools.jackson.core.FormatSchema;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.dataformat.csv.CsvFactory;
import tools.jackson.dataformat.csv.CsvSchema;

/**
 * Builds Jackson CSV schemas from a resolved {@link CsvFormatConfig}.
 *
 * @since 3.2.5
 */
@Internal
final class JacksonCsvFormats {

    private JacksonCsvFormats() {
    }

    static CsvSchema.Builder builder(CsvFormatConfig config, boolean useHeader) {
        return CsvSchema.builder()
            .setUseHeader(useHeader)
            .setColumnSeparator(config.delimiter())
            .setQuoteChar(config.quote())
            .setEscapeChar(config.escape())
            .setLineSeparator(config.lineSeparator())
            .setNullValue(config.nullValue())
            .setAllowComments(config.allowComments());
    }

    static CsvSchema schema(CsvFormatConfig config, boolean useHeader) {
        return builder(config, useHeader).build();
    }

    static CsvSchema lineSchema(CsvFormatConfig config) {
        return builder(config, false).build();
    }

    static String stripLineSeparator(String csv, String lineSeparator) {
        return csv.endsWith(lineSeparator)
            ? csv.substring(0, csv.length() - lineSeparator.length())
            : csv;
    }

    /**
     * Creates an {@link ObjectWriteContext} whose {@link ObjectWriteContext#getSchema()}
     * returns the given {@link CsvSchema}, so that schema settings (delimiter, quote,
     * null value, etc.) are applied to generators created by {@link CsvFactory}.
     */
    static ObjectWriteContext writeContext(CsvSchema schema, TokenStreamFactory factory) {
        return new ObjectWriteContext.Base() {
            @Override
            public FormatSchema getSchema() {
                return schema;
            }

            @Override
            public TokenStreamFactory tokenStreamFactory() {
                return factory;
            }
        };
    }

    /**
     * Creates an {@link ObjectReadContext} whose {@link ObjectReadContext#getSchema()}
     * returns the given {@link CsvSchema}, so that schema settings are applied to
     * parsers created by {@link CsvFactory}.
     */
    static ObjectReadContext readContext(CsvSchema schema, TokenStreamFactory factory) {
        return new ObjectReadContext.Base() {
            @Override
            public FormatSchema getSchema() {
                return schema;
            }

            @Override
            public TokenStreamFactory tokenStreamFactory() {
                return factory;
            }
        };
    }
}
