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
import io.micronaut.serde.annotation.Serdeable;

import java.util.Locale;

/**
 * An enum serialized by the value of a method, whose result a test changes as a redefined method body would.
 */
@Serdeable
public enum WatchedCode {
    ALPHA,
    BETA;

    private static volatile String prefix = "v1-";

    /**
     * Stands for an edit of the body of {@link #code()}.
     *
     * @param newPrefix What the method prefixes the names with from now on
     */
    public static void redefine(String newPrefix) {
        prefix = newPrefix;
    }

    /**
     * @return The value the constant is serialized as
     */
    @JsonValue
    public String code() {
        return prefix + name().toLowerCase(Locale.ROOT);
    }
}
