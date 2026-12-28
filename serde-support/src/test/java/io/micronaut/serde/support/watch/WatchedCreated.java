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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import io.micronaut.serde.annotation.Serdeable;

import java.util.Locale;

/**
 * An enum serialized by the value of a method and read back by an explicit creator, which the runtime enum serde
 * prefers to the value method: it builds no lookup of the values that an edit of the value method could leave stale.
 */
@Serdeable
public enum WatchedCreated {
    ONE,
    TWO;

    /**
     * @param code The serialized code
     * @return The constant
     */
    @JsonCreator
    public static WatchedCreated of(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }

    /**
     * @return The value the constant is serialized as
     */
    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
