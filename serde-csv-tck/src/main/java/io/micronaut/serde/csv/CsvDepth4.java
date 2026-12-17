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

/**
 * Test fixture: outermost level of a nested chain. The nested {@link CsvDepth3} is encoded
 * inline in a single cell, so the CSV contains four levels of nested beans. Uses
 * {@link Introspected} (not {@code @Serdeable}) so the runtime {@code CsvBeanDeserializer}
 * -- which propagates stream limits -- handles the whole chain.
 */
@Introspected
public record CsvDepth4(String name, @CsvFormat(delimiter = '|') CsvDepth3 next) {
}