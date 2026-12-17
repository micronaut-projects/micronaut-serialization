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

/**
 * Test fixture: {@link CsvProperty#ignore()} on properties. The ignored property should not
 * appear in CSV output even though the format requests a header row.
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
public record CsvExplicitIgnored(
    String name,
    @CsvProperty(ignore = true) String secret,
    String id
) {
}