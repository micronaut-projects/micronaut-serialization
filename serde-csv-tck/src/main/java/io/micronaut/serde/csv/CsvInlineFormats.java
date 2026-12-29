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

/**
 * Test fixture: properties with the same name and type but different inline formats.
 */
public final class CsvInlineFormats {

    private CsvInlineFormats() {
    }

    /**
     * A person separated by a pipe.
     *
     * @param person The person
     */
    @Serdeable
    @CsvFormat
    public record Pipe(@CsvFormat(delimiter = '|') Person person) {
    }

    /**
     * A person separated by a slash, with the columns in a different order.
     *
     * @param person The person
     */
    @Serdeable
    @CsvFormat
    public record Slash(@CsvFormat(delimiter = '/', columns = {"age", "name"}) Person person) {
    }
}
