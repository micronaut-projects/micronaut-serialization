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

import io.micronaut.serde.annotation.SerdeableGenerated;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Types with fewer properties than the serializer of a type needs to write a list of it in a loop of its own, with as
 * many as it can have for that, and with more.
 */
public final class SourceGenListLayouts {

    private SourceGenListLayouts() {
    }

    @SerdeableGenerated
    public record Two(long a, @Nullable String b) {
    }

    @SerdeableGenerated
    public record Three(long a, @Nullable String b, @Nullable List<String> c) {
    }

    @SerdeableGenerated
    public record Four(long a, @Nullable String b, @Nullable List<String> c, long d) {
    }

    @SerdeableGenerated
    public record Seven(long a, @Nullable String b, @Nullable List<String> c, long d, @Nullable String e, int f, @Nullable String g) {
    }

    @SerdeableGenerated
    public record Eight(long a, @Nullable String b, @Nullable List<String> c, long d, @Nullable String e, int f, @Nullable String g, @Nullable Three h) {
    }

    /**
     * The properties of {@link Seven}.
     */
    @SerdeableGenerated
    public static class SevenBean {
        private long a;
        private @Nullable String b;
        private @Nullable List<String> c;
        private long d;
        private @Nullable String e;
        private int f;
        private @Nullable String g;

        public long getA() {
            return a;
        }

        public void setA(long a) {
            this.a = a;
        }

        public @Nullable String getB() {
            return b;
        }

        public void setB(@Nullable String b) {
            this.b = b;
        }

        public @Nullable List<String> getC() {
            return c;
        }

        public void setC(@Nullable List<String> c) {
            this.c = c;
        }

        public long getD() {
            return d;
        }

        public void setD(long d) {
            this.d = d;
        }

        public @Nullable String getE() {
            return e;
        }

        public void setE(@Nullable String e) {
            this.e = e;
        }

        public int getF() {
            return f;
        }

        public void setF(int f) {
            this.f = f;
        }

        public @Nullable String getG() {
            return g;
        }

        public void setG(@Nullable String g) {
            this.g = g;
        }
    }

    /**
     * The properties of {@link Eight}.
     */
    @SerdeableGenerated
    public static class EightBean {
        private long a;
        private @Nullable String b;
        private @Nullable List<String> c;
        private long d;
        private @Nullable String e;
        private int f;
        private @Nullable String g;
        private @Nullable Three h;

        public long getA() {
            return a;
        }

        public void setA(long a) {
            this.a = a;
        }

        public @Nullable String getB() {
            return b;
        }

        public void setB(@Nullable String b) {
            this.b = b;
        }

        public @Nullable List<String> getC() {
            return c;
        }

        public void setC(@Nullable List<String> c) {
            this.c = c;
        }

        public long getD() {
            return d;
        }

        public void setD(long d) {
            this.d = d;
        }

        public @Nullable String getE() {
            return e;
        }

        public void setE(@Nullable String e) {
            this.e = e;
        }

        public int getF() {
            return f;
        }

        public void setF(int f) {
            this.f = f;
        }

        public @Nullable String getG() {
            return g;
        }

        public void setG(@Nullable String g) {
            this.g = g;
        }

        public @Nullable Three getH() {
            return h;
        }

        public void setH(@Nullable Three h) {
            this.h = h;
        }
    }
}
