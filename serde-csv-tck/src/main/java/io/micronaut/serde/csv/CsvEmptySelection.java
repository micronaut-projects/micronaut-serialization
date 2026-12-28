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
package io.micronaut.serde.csv;

import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;
import org.jspecify.annotations.Nullable;

/**
 * Selects only an ignored property of an inline value.
 *
 * @param id   The id
 * @param item The inline value
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
public record CsvEmptySelection(int id, @CsvFormat(columns = "hidden", delimiter = '|') Item item) {

    /**
     * The inline value.
     *
     * @param name   A property that is not selected
     * @param hidden A property that is ignored
     */
    @Serdeable
    public record Item(@Nullable String name, @CsvProperty(ignore = true) @Nullable String hidden) {
    }
}
