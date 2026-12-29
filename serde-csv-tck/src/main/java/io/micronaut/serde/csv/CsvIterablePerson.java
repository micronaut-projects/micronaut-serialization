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

import java.util.List;

/**
 * A serializable POJO that incidentally implements {@link Iterable} but is NOT intended to be
 * treated as a CSV list. It must be serialized/deserialized as a single bean (one row, its
 * properties as columns), just like Jackson Databind treats an {@code Iterable}-implementing
 * POJO as a bean rather than a collection.
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
public record CsvIterablePerson(String name, int age) implements Iterable<String> {

    @Override
    public java.util.Iterator<String> iterator() {
        return List.of(name).iterator();
    }
}
