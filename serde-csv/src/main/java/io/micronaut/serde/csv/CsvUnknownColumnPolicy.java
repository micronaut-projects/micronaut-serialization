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

import io.micronaut.core.annotation.Internal;

/**
 * Policy for handling a value key or file column that the explicit {@link CsvHeader} does not name.
 *
 * <p><b>IGNORE</b> (default): the key/column is dropped silently. This matches Jackson CSV's
 * {@code CsvSchema} projection semantics and enables subset exports, {@code @JsonAnyGetter}
 * properties, and {@link io.micronaut.serde.annotation.Serdeable#Serializable}-only subtypes
 * that the union header cannot enumerate.</p>
 *
 * <p><b>STRICT</b>: throws a {@link io.micronaut.serde.csv.error.CsvException} naming the
 * offending key and runtime subtype. Use this to catch hand-written headers missing a subtype
 * column.</p>
 *
 * @since 3.3.0
 */
@Internal
public enum CsvUnknownColumnPolicy {
    /**
     * Ignore keys not in the header (projection behavior).
     */
    IGNORE,

    /**
     * Throw on keys not in the header.
     */
    STRICT
}
