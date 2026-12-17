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
import io.micronaut.serde.csv.annotation.CsvProperty;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Test fixture for heterogeneous CSV lists: Dog subtype whose {@code barkVolume} property is
 * mapped to the {@code bark_volume} CSV column.
 */
@Serdeable
public class CsvHeterogeneousDogRenamed extends CsvHeterogeneousAnimal {

    @CsvProperty(name = "bark_volume")
    @Nullable Integer barkVolume;

    public CsvHeterogeneousDogRenamed() {
    }

    public CsvHeterogeneousDogRenamed(@Nullable String name, @Nullable Integer barkVolume) {
        super("dog_renamed", name);
        this.barkVolume = barkVolume;
    }

    @Nullable
    public Integer getBarkVolume() {
        return barkVolume;
    }

    public void setBarkVolume(@Nullable Integer barkVolume) {
        this.barkVolume = barkVolume;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        CsvHeterogeneousDogRenamed dog = (CsvHeterogeneousDogRenamed) o;
        return Objects.equals(type, dog.type)
            && Objects.equals(name, dog.name)
            && Objects.equals(barkVolume, dog.barkVolume);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, name, barkVolume);
    }

    @Override
    public String toString() {
        return "CsvHeterogeneousDogRenamed{type='" + type + "', name='" + name + "', barkVolume=" + barkVolume + '}';
    }
}