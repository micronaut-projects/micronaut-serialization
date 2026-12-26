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
package io.micronaut.serde.jackson.compiletime;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.serde.annotation.SerdeableGenerated;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Lists of types whose serializers are generated: one that is written by a single method, and two that several write.
 *
 * @param small A list
 * @param wide  A set
 * @param beans A collection
 */
@SerdeableGenerated
public record SourceGenListShape(@Nullable List<@Nullable Small> small,
                                 @Nullable Set<Wide> wide,
                                 @Nullable Collection<@Nullable WideBean> beans) {

    private static @Nullable String checked(@Nullable String value) {
        if ("fail".equals(value)) {
            throw new IllegalStateException("not readable");
        }
        return value;
    }

    /**
     * @param id   A primitive
     * @param name Text that fails to be read where it says so
     */
    @SerdeableGenerated
    public record Small(int id, @Nullable String name) {

        @Override
        public @Nullable String name() {
            return checked(name);
        }
    }

    /**
     * @param value  A primitive that is written as an integer where that is asked for
     * @param boxed  The same as an object
     * @param single A primitive of the other type that is
     * @param text   Text
     */
    @SerdeableGenerated
    public record Measure(double value, @Nullable Double boxed, float single, @Nullable String text) {
    }

    /**
     * @param id     A primitive
     * @param text   Text with a name that is escaped where an encoder is told to
     * @param owner  Text with a name that is escaped where an apostrophe is the quote
     * @param active A primitive
     * @param count  A number with a name that is escaped where an underscore is the quote
     * @param first  An object
     * @param rest   A list
     * @param last   Text that fails to be read where it says so
     */
    @SerdeableGenerated
    public record Wide(long id, @JsonProperty("naïve") String text,
                       @JsonProperty("owner'sName") @Nullable String owner, boolean active,
                       @JsonProperty("item_count") @Nullable Integer count, @Nullable Small first,
                       @Nullable List<@Nullable Small> rest, @Nullable String last) {

        @Override
        public @Nullable String last() {
            return checked(last);
        }
    }

    /**
     * The same with getters.
     */
    @SerdeableGenerated
    public static class WideBean {
        private long id;
        private @Nullable String name;
        private @Nullable List<@Nullable Small> rest;
        private @Nullable Integer count;
        private @Nullable String last;

        public long getId() {
            return id;
        }

        public void setId(long id) {
            this.id = id;
        }

        public @Nullable String getName() {
            return name;
        }

        public void setName(@Nullable String name) {
            this.name = name;
        }

        public @Nullable List<@Nullable Small> getRest() {
            return rest;
        }

        public void setRest(@Nullable List<@Nullable Small> rest) {
            this.rest = rest;
        }

        public @Nullable Integer getCount() {
            return count;
        }

        public void setCount(@Nullable Integer count) {
            this.count = count;
        }

        public @Nullable String getLast() {
            return checked(last);
        }

        public void setLast(@Nullable String last) {
            this.last = last;
        }
    }
}
