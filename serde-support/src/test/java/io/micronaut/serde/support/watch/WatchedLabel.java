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

/**
 * A value enum whose value method holds a string literal that reads like the descriptor of a class it never uses, and
 * uses a class whose name holds an {@code L} within it.
 */
@Serdeable
public enum WatchedLabel {
    PLAIN;

    private static final String DESCRIPTOR_LIKE = "Lio/micronaut/serde/support/watch/WatchedLabelText;";
    private static final WatchedLabelFormat FORMAT = new WatchedLabelFormat();

    /**
     * @return The value the constant is serialized as
     */
    @JsonValue
    public String label() {
        return FORMAT.apply(DESCRIPTOR_LIKE.isEmpty() ? "" : name());
    }
}
