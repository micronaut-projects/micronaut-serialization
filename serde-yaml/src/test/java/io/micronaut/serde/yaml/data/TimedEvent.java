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
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Duration;

/**
 * An event of a subtype named by a discriminator, with a duration in seconds that can precede it.
 */
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes(@JsonSubTypes.Type(value = TimedEvent.Started.class, name = "started"))
public sealed interface TimedEvent permits TimedEvent.Started {

    /**
     * @return The duration in seconds
     */
    Duration after();

    /**
     * The started event.
     *
     * @param after The duration in seconds
     */
    @Serdeable
    record Started(@JsonFormat(shape = JsonFormat.Shape.NUMBER) Duration after) implements TimedEvent {
    }
}
