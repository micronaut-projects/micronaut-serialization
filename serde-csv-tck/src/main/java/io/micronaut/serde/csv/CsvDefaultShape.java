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

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.csv.annotation.CsvFormat;
import org.jspecify.annotations.Nullable;

/**
 * A polymorphic type with a default implementation.
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "kind",
    defaultImpl = CsvDefaultShape.Other.class)
@JsonSubTypes({
    @JsonSubTypes.Type(value = CsvDefaultShape.Dot.class, name = "dot"),
    @JsonSubTypes.Type(value = CsvDefaultShape.Other.class, name = "other")
})
public interface CsvDefaultShape {

    /**
     * A named subtype.
     *
     * @param label The label
     */
    @Serdeable
    record Dot(@Nullable String label) implements CsvDefaultShape {
    }

    /**
     * The default implementation.
     *
     * @param label The label
     */
    @Serdeable
    record Other(@Nullable String label) implements CsvDefaultShape {
    }
}
