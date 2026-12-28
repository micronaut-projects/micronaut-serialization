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
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serde;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;
import jakarta.inject.Singleton;

import java.io.IOException;

/**
 * Has properties whose serdes write an object into the cell.
 *
 * @param point The point
 * @param size  The size
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
public record CsvObjectCodecs(
    @CsvFormat(delimiter = '|', columns = {"x", "y"})
    @Serdeable.Serializable(using = PointSerde.class, as = String.class)
    @Serdeable.Deserializable(using = PointSerde.class, as = String.class)
    Point point,
    @CsvFormat(delimiter = '/', columns = {"width", "height"})
    @Serdeable.Serializable(using = SizeSerde.class)
    @Serdeable.Deserializable(using = SizeSerde.class)
    Size size
) {

    /**
     * A type with a column name the serde does not use.
     *
     * @param x The first coordinate
     * @param y The second coordinate
     */
    @Serdeable
    public record Point(@CsvProperty(name = "east") int x, int y) {
    }

    /**
     * Writes a point as an object. It only supports properties of type {@link Point}.
     */
    @Singleton
    public static final class PointSerde implements Serde<Point> {

        @Override
        public Serializer<Point> createSpecific(EncoderContext context, Argument<? extends Point> type) {
            requirePoint(type);
            return this;
        }

        @Override
        public Deserializer<Point> createSpecific(DecoderContext context, Argument<? super Point> type) {
            requirePoint(type);
            return this;
        }

        private static void requirePoint(Argument<?> type) {
            if (type.getType() != Point.class) {
                throw new IllegalArgumentException("Unexpected type " + type);
            }
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Point> type, Point value) throws IOException {
            Encoder object = encoder.encodeObject(type);
            // Not in the order of the columns
            object.encodeKey("y");
            object.encodeInt(value.y());
            object.encodeKey("x");
            object.encodeInt(value.x());
            object.finishStructure();
        }

        @Override
        public Point deserialize(Decoder decoder, DecoderContext context, Argument<? super Point> type) throws IOException {
            Decoder object = decoder.decodeObject(type);
            int x = 0;
            int y = 0;
            String key;
            while ((key = object.decodeKey()) != null) {
                if (key.equals("x")) {
                    x = object.decodeInt();
                } else {
                    y = object.decodeInt();
                }
            }
            object.finishStructure();
            return new Point(x, y);
        }
    }

    /**
     * A type without an introspection.
     *
     * @param width  The width
     * @param height The height
     */
    public record Size(int width, int height) {
    }

    /**
     * Writes a size as an object.
     */
    @Singleton
    public static final class SizeSerde implements Serde<Size> {

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Size> type, Size value) throws IOException {
            Encoder object = encoder.encodeObject(type);
            object.encodeKey("width");
            object.encodeInt(value.width());
            object.encodeKey("height");
            object.encodeInt(value.height());
            object.finishStructure();
        }

        @Override
        public Size deserialize(Decoder decoder, DecoderContext context, Argument<? super Size> type) throws IOException {
            Decoder object = decoder.decodeObject(type);
            object.decodeKey();
            int width = object.decodeInt();
            object.decodeKey();
            int height = object.decodeInt();
            object.finishStructure();
            return new Size(width, height);
        }
    }
}
