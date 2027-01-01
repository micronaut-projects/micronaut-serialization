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
 * Test fixture: nested record with reordered columns.
 * The CSV columns are in different order than the record component order.
 * Uses inline format with a different delimiter.
 */
@Serdeable
public record CsvNestedReordered(
    String id,
    @CsvFormat(delimiter = '|') Inner inner
) {
    @Serdeable
    @CsvFormat(delimiter = '|')
    public record Inner(
        String b,
        String a
    ) {
    }
}
