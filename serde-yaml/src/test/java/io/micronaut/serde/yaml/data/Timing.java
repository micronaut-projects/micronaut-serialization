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
package io.micronaut.serde.yaml.data;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Duration;

/**
 * Durations written as numbers: seconds, with a fraction, and milliseconds.
 *
 * @param seconds The duration in seconds
 * @param millis  The duration in milliseconds
 */
@Serdeable
public record Timing(@JsonFormat(shape = JsonFormat.Shape.NUMBER) Duration seconds,
                     @JsonFormat(shape = JsonFormat.Shape.NUMBER_INT) Duration millis) {
}
