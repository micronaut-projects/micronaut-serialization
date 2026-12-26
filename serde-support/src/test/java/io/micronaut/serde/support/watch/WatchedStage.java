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
 * An enum whose constants override the value method with bodies that leave the value to a helper class, which the
 * enum itself does not refer to.
 */
@Serdeable
public enum WatchedStage {
    OPEN {
        @Override
        public String stage() {
            return WatchedStages.format(this);
        }
    },
    CLOSED {
        @Override
        public String stage() {
            return WatchedStages.format(this);
        }
    };

    /**
     * @return The value the constant is serialized as
     */
    @JsonValue
    public String stage() {
        return name();
    }
}
