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

import io.micronaut.serde.csv.annotation.CsvFormat;
import org.jspecify.annotations.Nullable;

public class CsvSemiColonCat extends CsvSemiColonAnimal {

    @Nullable Integer lives;

    public CsvSemiColonCat() {
    }

    public CsvSemiColonCat(@Nullable String name, @Nullable Integer lives) {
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
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        CsvSemiColonCat cat = (CsvSemiColonCat) o;
        return lives == cat.lives;
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + (lives != null ? lives.hashCode() : 0);
        return result;
    }

    @Override
    public String toString() {
        return "CsvSemiColonCat{type='" + type + "', name='" + name + "', lives=" + lives + '}';
    }
}
