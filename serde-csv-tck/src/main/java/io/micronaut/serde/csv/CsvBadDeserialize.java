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

import io.micronaut.core.annotation.Introspected;
import io.micronaut.serde.csv.annotation.CsvFormat;

import java.time.LocalDate;

/**
 * A bean with a property whose registered deserializer will reject an invalid
 * CSV cell value. Used to verify that fallback deserialization failures are
 * not silently swallowed by {@link CsvBeanDeserializer}.
 *
 * @param id   The row id
 * @param date A date property; invalid values should fail rather than
 *             falling back to {@link io.micronaut.core.convert.ConversionService}
 */
@Introspected
@CsvFormat
public record CsvBadDeserialize(String id, LocalDate date) {
}
