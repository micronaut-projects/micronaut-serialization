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
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serde;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.csv.annotation.CsvFormat;
import jakarta.inject.Singleton;

import java.io.IOException;

/**
 * Has properties of the same type that select different serdes.
 *
 * @param upper  Written in upper case
 * @param dashed Written with dashes
 * @param plain  Written as is
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
public record CsvCustomSerdes(
    @Serdeable.Serializable(using = UpperSerde.class)
    @Serdeable.Deserializable(using = UpperSerde.class)
    Code upper,
    @Serdeable.Serializable(using = DashedSerde.class)
    @Serdeable.Deserializable(using = DashedSerde.class)
    Code dashed,
    String plain
) {

    /**
     * Writes text in upper case.
     */
    @Singleton
    public static final class UpperSerde implements Serde<Code> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Code> type, Code value) throws IOException {
            encoder.encodeString(value.text().toUpperCase());
        }

        @Override
        public Code deserialize(Decoder decoder, DecoderContext context, Argument<? super Code> type) throws IOException {
            return new Code(decoder.decodeString().toLowerCase());
        }
    }

    /**
     * Writes underscores as dashes.
     */
    @Singleton
    public static final class DashedSerde implements Serde<Code> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Code> type, Code value) throws IOException {
            encoder.encodeString(value.text().replace('_', '-'));
        }

        @Override
        public Code deserialize(Decoder decoder, DecoderContext context, Argument<? super Code> type) throws IOException {
            return new Code(decoder.decodeString().replace('-', '_'));
        }
    }

    /**
     * The type both serdes convert.
     *
     * @param text The text
     */
    public record Code(String text) {
    }
}
