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
package io.micronaut.serde.support.watch;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/**
 * Gives the enums implementing it the method they are serialized by, whose result a test changes as a redefined
 * method body would.
 */
public interface WatchedLabelled {

    /**
     * Stands for an edit of the body of {@link #label()}.
     *
     * @param newPrefix What the method prefixes the names with from now on
     */
    static void redefine(String newPrefix) {
        Prefix.value = newPrefix;
    }

    /**
     * @return The name of the constant
     */
    String name();

    /**
     * @return The value the constant is serialized as
     */
    @JsonValue
    default String label() {
        return Prefix.value + name().toLowerCase(Locale.ROOT);
    }

    /**
     * Holds the prefix, which an interface cannot hold in a mutable field.
     */
    final class Prefix {
        private static volatile String value = "v1-";

        private Prefix() {
        }
    }
}
