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

import java.io.Serial;
import java.math.BigDecimal;

/**
 * A floating-point number buffered from a token, with the digits and scale it was written with. It is a
 * {@link BigDecimal} with the digits of the token, for a reader that asks for a {@link BigDecimal} or for an
 * {@linkplain ExactDecimalDecoder exact decimal}, and otherwise the {@code double} the token parses to, as the number
 * buffered for it was before: its primitive values are those of the {@code double}, and
 * {@link #toBufferedNumber()} gives the {@link Double} that an arbitrary value is.
 */
@Internal
public final class BufferedDecimal extends BigDecimal {

    @Serial
    private static final long serialVersionUID = 1L;

    private final double doubleValue;
    private final String text;

    private BufferedDecimal(BigDecimal exact, double doubleValue, String text) {
        super(exact.unscaledValue(), exact.scale());
        this.doubleValue = doubleValue;
        this.text = text;
    }

    /**
     * The number to buffer for a floating-point token.
     *
     * @param text        The text of the token
     * @param doubleValue The {@code double} the token parses to
     * @return A {@link BufferedDecimal}, or the {@link Double} for a token that is not a decimal, such as NaN
     */
    public static Number of(String text, double doubleValue) {
        // kept whatever the double, which a decimal even of few digits can differ from in its scale, such as 1.2300,
        // or in its value, past the range of a double or held only as a subnormal
        try {
            return new BufferedDecimal(new BigDecimal(text), doubleValue, text);
        } catch (NumberFormatException _) {
            return doubleValue;
        }
    }

    /**
     * The number to buffer for a floating-point token of a format that reads its decimals itself, whose text may not be
     * written as a {@link BigDecimal} reads one.
     *
     * @param exact       The decimal the token is
     * @param doubleValue The {@code double} the token parses to
     * @param text        The text of the token
     * @return The {@link BufferedDecimal}
     */
    public static BufferedDecimal of(BigDecimal exact, double doubleValue, String text) {
        return new BufferedDecimal(exact, doubleValue, text);
    }

    /**
     * @return The text of the token, which a string read of the number gives, as it gives it for the token itself
     */
    public String text() {
        return text;
    }

    /**
     * @return The digits of the token, as a plain {@link BigDecimal}
     */
    public BigDecimal toExact() {
        return new BigDecimal(unscaledValue(), scale());
    }

    /**
     * @return The {@link Double} buffered for the token before
     */
    public Double toBufferedNumber() {
        return doubleValue;
    }

    @Override
    public double doubleValue() {
        return doubleValue;
    }

    @Override
    public float floatValue() {
        return (float) doubleValue;
    }

    @Override
    public long longValue() {
        return (long) doubleValue;
    }

    @Override
    public int intValue() {
        return (int) doubleValue;
    }
}
