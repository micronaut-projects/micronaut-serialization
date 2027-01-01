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

public class CsvSemiColonDog extends CsvSemiColonAnimal {

    @Nullable Integer barkVolume;

    public CsvSemiColonDog() {
    }

    public CsvSemiColonDog(@Nullable String name, @Nullable Integer barkVolume) {
        super("dog", name);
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
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        CsvSemiColonDog dog = (CsvSemiColonDog) o;
        return barkVolume == dog.barkVolume;
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + (barkVolume != null ? barkVolume.hashCode() : 0);
        return result;
    }

    @Override
    public String toString() {
        return "CsvSemiColonDog{type='" + type + "', name='" + name + "', barkVolume=" + barkVolume + '}';
    }
}
