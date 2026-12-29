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

import java.util.Map;

/**
 * Fixture for a property holding a map encoded as a single inline CSV cell. The column names
 * of the format are the keys of the resulting map, in order.
 *
 * @param id   The row id
 * @param attrs The attributes encoded as an inline object record
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
public record CsvInlineMapProperty(String id, @CsvFormat(delimiter = '|', columns = {"color", "value"}) Map<String, String> attrs) {
}
