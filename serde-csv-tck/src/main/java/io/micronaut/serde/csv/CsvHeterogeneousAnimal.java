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
import org.jspecify.annotations.Nullable;

/**
 * Test fixture for heterogeneous CSV lists: a subtyped parent {@code Animal} with runtime
 * subtypes {@link CsvHeterogeneousDog} and {@link CsvHeterogeneousCat}.
 */
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = CsvHeterogeneousDog.class, name = "dog"),
    @JsonSubTypes.Type(value = CsvHeterogeneousCat.class, name = "cat"),
    @JsonSubTypes.Type(value = CsvHeterogeneousDogRenamed.class, name = "dog_renamed")
})
public abstract class CsvHeterogeneousAnimal {

    @Nullable String type;
    @Nullable String name;

    public CsvHeterogeneousAnimal() {
    }

    public CsvHeterogeneousAnimal(@Nullable String type, @Nullable String name) {
        this.type = type;
        this.name = name;
    }

    @Nullable
    public String getType() {
        return type;
    }

    public void setType(@Nullable String type) {
        this.type = type;
    }

    @Nullable
    public String getName() {
        return name;
    }

    public void setName(@Nullable String name) {
        this.name = name;
    }
}
