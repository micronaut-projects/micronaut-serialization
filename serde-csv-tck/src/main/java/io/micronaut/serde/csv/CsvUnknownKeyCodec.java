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
package io.micronaut.serde.csv;

import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;
import jakarta.inject.Singleton;

import java.io.IOException;

/**
 * Has a property whose serializer writes a name of the type that is not a configured column.
 *
 * @param point The point
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
public record CsvUnknownKeyCodec(
    @CsvFormat(columns = {"x", "y"})
    @Serdeable.Serializable(using = EastSerializer.class)
    Point point
) {

    /**
     * A type with a renamed column.
     *
     * @param x The first coordinate
     * @param y The second coordinate
     */
    @Serdeable
    public record Point(@CsvProperty(name = "east") int x, int y) {
    }

    /**
     * Writes the declared name instead of the configured one.
     */
    @Singleton
    public static final class EastSerializer implements Serializer<Point> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Point> type, Point value) throws IOException {
            Encoder object = encoder.encodeObject(type);
            object.encodeKey("east");
            object.encodeInt(value.x());
            object.finishStructure();
        }
    }
}
