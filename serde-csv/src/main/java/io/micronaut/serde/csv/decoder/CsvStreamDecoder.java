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
package io.micronaut.serde.csv.decoder;

import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;

import java.io.IOException;
import java.util.List;

/**
 * A CSV stream decoder capable of iterating over multiple records.
 */
public interface CsvStreamDecoder extends Decoder {
    boolean hasNextRow() throws IOException;

    boolean hasNextRow(Argument<?> type) throws IOException;

    /**
     * Returns the column names read from the file header row when available.
     *
     * @return The header column names, or an empty list when there is no header row
     */
    default List<String> headerColumns() {
        return List.of();
    }

    /**
     * Overrides the format used to parse the stream, for example when the caller supplies a
     * header with an ABSENT mode so the first record is not consumed as a header row.
     * <p>
     * Decoders that cannot support an override keep the default behavior.
     *
     * @param config The format to use for parsing
     * @since 3.3.0
     */
    default void configureFormat(CsvFormatConfig config) {
        // No-op by default
    }
}
