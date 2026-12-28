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
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * A CSV stream decoder capable of iterating over multiple records.
 */
public interface CsvStreamDecoder extends Decoder {
    boolean hasNextRow() throws IOException;

    boolean hasNextRow(Argument<?> type) throws IOException;

    /**
     * Checks for another record, parsing the input with the given format. The format of a decoder
     * is fixed by the first call, because the input cannot be parsed again.
     *
     * @param format The format of the document
     * @return Whether there is another record
     * @throws IOException If the input cannot be read
     * @since 3.3.0
     */
    default boolean hasNextRow(CsvFormatConfig format) throws IOException {
        return hasNextRow();
    }

    /**
     * Reads the next record without mapping it to a type. The cells are keyed by the header row, or
     * by the columns of the format when the document has no header row.
     *
     * @param format The format of the document
     * @return The cells of the record keyed by column name
     * @throws IOException If the input cannot be read
     * @since 3.3.0
     */
    default Map<String, @Nullable String> nextRow(CsvFormatConfig format) throws IOException {
        throw new UnsupportedOperationException("This decoder does not read records");
    }

    /**
     * Returns the column names read from the file header row when available.
     *
     * @return The header column names, or an empty list when there is no header row
     */
    default List<String> headerColumns() {
        return List.of();
    }
}
