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
package io.micronaut.serde.support.util;

import io.micronaut.core.annotation.Internal;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.WrappedDecoder;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;

/**
 * Optional internal decoder capability for reading a floating-point number token with the digits it was written with.
 * {@link Decoder#decodeArbitrary()} gives such a token as the decoder's own number, a {@link Double} for most, which
 * loses digits a decimal number of seconds needs.
 *
 * @since 3.3
 */
@Internal
public interface ExactDecimalDecoder {

    /**
     * Decodes the next value as {@link Decoder#decodeArbitrary()} does, except that a floating-point number token is a
     * {@link BigDecimal} with the digits it was written with, and that a single element array is its element, as a
     * scalar read unwraps one, if the coercion policy allows it.
     *
     * @return The value
     * @throws IOException If an unrecoverable error occurs
     */
    @Nullable Object decodeArbitraryExactDecimal() throws IOException;

    /**
     * Decodes the next value with any decoder, see {@link #decodeArbitraryExactDecimal()}. A decoder without the
     * capability, itself or through the decoders it wraps, gives the value of {@link Decoder#decodeArbitrary()}.
     *
     * @param decoder The decoder
     * @return The value
     * @throws IOException If an unrecoverable error occurs
     */
    static @Nullable Object decodeArbitraryExactDecimal(Decoder decoder) throws IOException {
        ExactDecimalDecoder exact = find(decoder);
        return exact != null ? exact.decodeArbitraryExactDecimal() : decoder.decodeArbitrary();
    }

    /**
     * Finds the decoder that gives exact decimals, the decoder itself or one it wraps.
     *
     * @param decoder The decoder
     * @return The decoder that gives exact decimals, or {@code null} if neither it nor a decoder it wraps does
     * @throws IOException If a wrapped decoder cannot be obtained
     */
    static @Nullable ExactDecimalDecoder find(Decoder decoder) throws IOException {
        Decoder current = decoder;
        while (!(current instanceof ExactDecimalDecoder) && current instanceof WrappedDecoder wrapped) {
            current = wrapped.wrappedDecoder();
        }
        return current instanceof ExactDecimalDecoder exact ? exact : null;
    }
}
