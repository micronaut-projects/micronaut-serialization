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

import java.util.Locale;

/**
 * Formats the values of {@link WatchedStage}.
 */
public final class WatchedStages {

    private static volatile String prefix = "v1-";

    private WatchedStages() {
    }

    /**
     * Stands for an edit of the body of {@link #format(Enum)}.
     *
     * @param newPrefix What the method prefixes the names with from now on
     */
    public static void redefine(String newPrefix) {
        prefix = newPrefix;
    }

    /**
     * @param constant The constant
     * @return The value it is serialized as
     */
    static String format(Enum<?> constant) {
        return prefix + constant.name().toLowerCase(Locale.ROOT);
    }
}
