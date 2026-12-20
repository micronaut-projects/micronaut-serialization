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
 * A floating-point number buffered from a token with more digits than a {@code double} holds. It is a
 * {@link BigDecimal} with the digits of the token, for a reader that asks for a {@link BigDecimal} or for an
 * {@linkplain ExactDecimalDecoder exact decimal}, and otherwise the {@code double} the token parses to, as the number
 * buffered for it was before: its primitive values are those of the {@code double}, and
 * {@link #toBufferedNumber()} gives the {@link Double} that an arbitrary value is.
 */
@Internal
public final class BufferedDecimal extends BigDecimal {

    @Serial
    private static final long serialVersionUID = 1L;
    /**
     * A {@code double} holds any decimal of at most this many significant digits exactly enough to give it back.
     */
    private static final int DOUBLE_DIGITS = 15;

    private final double doubleValue;

    private BufferedDecimal(String text, double doubleValue) {
        super(text);
        this.doubleValue = doubleValue;
    }

    /**
     * The number to buffer for a floating-point token.
     *
     * @param text        The text of the token
     * @param doubleValue The {@code double} the token parses to
     * @return The {@link Double}, if it gives back the digits of the token, otherwise a {@link BufferedDecimal}
     */
    public static Number of(String text, double doubleValue) {
        int digits = significantDigits(text);
        boolean inRange = Double.isFinite(doubleValue) && (doubleValue != 0 || digits == 0);
        // a subnormal double holds fewer digits, so only a normal one, or zero, is taken without a comparison
        boolean normal = doubleValue == 0 || Math.abs(doubleValue) >= Double.MIN_NORMAL;
        if (inRange && normal && digits <= DOUBLE_DIGITS) {
            return doubleValue;
        }
        BufferedDecimal exact;
        try {
            exact = new BufferedDecimal(text, doubleValue);
        } catch (NumberFormatException _) {
            // not a decimal, such as NaN
            return doubleValue;
        }
        // a decimal past the range of a double, which overflows to infinity or underflows to zero, keeps its digits too
        return inRange && exact.compareTo(BigDecimal.valueOf(doubleValue)) == 0 ? doubleValue : exact;
    }

    private static int significantDigits(String text) {
        int digits = 0;
        boolean leading = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 'e' || c == 'E') {
                break;
            }
            if (c >= '0' && c <= '9' && (c != '0' || !leading)) {
                leading = false;
                digits++;
            }
        }
        return digits;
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
