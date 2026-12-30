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
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Test fixture for heterogeneous CSV lists: Cat subtype with a {@code lives} property.
 */
@Serdeable
public class CsvHeterogeneousCat extends CsvHeterogeneousAnimal {

    @Nullable Integer lives;

    public CsvHeterogeneousCat() {
    }

    public CsvHeterogeneousCat(@Nullable String name, @Nullable Integer lives) {
        super("cat", name);
        this.lives = lives;
    }

    @Nullable
    public Integer getLives() {
        return lives;
    }

    public void setLives(@Nullable Integer lives) {
        this.lives = lives;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        CsvHeterogeneousCat cat = (CsvHeterogeneousCat) o;
        return Objects.equals(type, cat.type)
            && Objects.equals(name, cat.name)
            && Objects.equals(lives, cat.lives);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, name, lives);
    }

    @Override
    public String toString() {
        return "CsvHeterogeneousCat{type='" + type + "', name='" + name + "', lives=" + lives + '}';
    }
}
