/*
 * Copyright 2017-2023 original authors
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
package io.micronaut.serde.support.serdes;

import io.micronaut.serde.Encoder;
import io.micronaut.serde.config.SerdeConfiguration;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.concurrent.TimeUnit;

abstract non-sealed class NumericSupportTemporalSerde<T extends TemporalAccessor> extends DefaultFormattedTemporalSerde<T> {
    private static final BigInteger NS_FACTOR = BigInteger.valueOf(1_000_000_000);

    private final SerdeConfiguration.TimeShape writeShape;
    private final SerdeConfiguration.NumericTimeUnit numericUnit;
    private final SerdeConfiguration.NumericTimeUnit integerUnit;

    /**
     * @param stringFormatter The resolved string formatter
     * @param legacyUnit      The unit to use in place of {@link io.micronaut.serde.config.SerdeConfiguration.NumericTimeUnit#LEGACY}
     * @param writeShape      The configured write shape
     * @param numericUnit     The configured numeric time unit
     */
    NumericSupportTemporalSerde(
        DateTimeFormatter stringFormatter,
        SerdeConfiguration.NumericTimeUnit legacyUnit,
        SerdeConfiguration.TimeShape writeShape,
        SerdeConfiguration.NumericTimeUnit numericUnit
    ) {
        this(stringFormatter, null, legacyUnit, writeShape, numericUnit);
    }

    /**
     * @param stringFormatter The resolved string formatter
     * @param isoFormatter    The JDK formatter that {@link #formatIso} and {@link #parseIso} reproduce
     * @param legacyUnit      The unit to use in place of {@link io.micronaut.serde.config.SerdeConfiguration.NumericTimeUnit#LEGACY}
     * @param writeShape      The configured write shape
     * @param numericUnit     The configured numeric time unit
     */
    NumericSupportTemporalSerde(
        DateTimeFormatter stringFormatter,
        @Nullable DateTimeFormatter isoFormatter,
        SerdeConfiguration.NumericTimeUnit legacyUnit,
        SerdeConfiguration.TimeShape writeShape,
        SerdeConfiguration.NumericTimeUnit numericUnit
    ) {
        this(stringFormatter, isoFormatter, legacyUnit, writeShape, numericUnit, numericUnit);
    }

    /**
     * @param stringFormatter The resolved string formatter
     * @param isoFormatter    The JDK formatter that {@link #formatIso} and {@link #parseIso} reproduce
     * @param legacyUnit      The unit to use in place of {@link io.micronaut.serde.config.SerdeConfiguration.NumericTimeUnit#LEGACY}
     * @param writeShape      The configured write shape
     * @param numericUnit     The configured numeric time unit
     * @param integerUnit     The unit of an integer that is read: Jackson reads an integer in milliseconds with
     *                        {@code @JsonFormat(shape = NUMBER_INT)}, and a decimal still in {@code numericUnit}
     */
    NumericSupportTemporalSerde(
        DateTimeFormatter stringFormatter,
        @Nullable DateTimeFormatter isoFormatter,
        SerdeConfiguration.NumericTimeUnit legacyUnit,
        SerdeConfiguration.TimeShape writeShape,
        SerdeConfiguration.NumericTimeUnit numericUnit,
        SerdeConfiguration.NumericTimeUnit integerUnit
    ) {
        super(stringFormatter, isoFormatter);
        this.writeShape = writeShape;
        this.numericUnit = normalizeNumericUnit(numericUnit, legacyUnit);
        this.integerUnit = normalizeNumericUnit(integerUnit, legacyUnit);
    }

    protected abstract T fromNanos(long seconds, int nanos);

    protected abstract long getSecondPart(T value);

    protected abstract int getNanoPart(T value);

    @Override
    final T deserializeFallback(DateTimeException exc, String str) {
        BigDecimal raw;
        try {
            raw = new BigDecimal(str);
        } catch (NumberFormatException e) {
            exc.addSuppressed(e);
            throw exc;
        }
        return fromDecimal(raw, IsoTemporalFormat.isPlainInteger(str, Integer.MAX_VALUE) ? integerUnit : numericUnit);
    }

    @Override
    final @Nullable T parseNumber(String text) {
        if (IsoTemporalFormat.isPlainInteger(text, IsoTemporalFormat.MAX_LONG_DIGITS)) {
            // the same truncation toward zero as fromDecimal, without BigDecimal
            long value = Long.parseLong(text);
            return switch (integerUnit) {
                case LEGACY -> throw new AssertionError("Should be replaced in constructor");
                case SECONDS -> fromNanos(value, 0);
                case MILLISECONDS -> fromNanos(value / 1_000, (int) (value % 1_000) * 1_000_000);
                case NANOSECONDS -> fromNanos(value / 1_000_000_000, (int) (value % 1_000_000_000));
            };
        }
        if (!isPlainDecimal(text)) {
            return null;
        }
        return fromDecimal(new BigDecimal(text), IsoTemporalFormat.isPlainInteger(text, Integer.MAX_VALUE) ? integerUnit : numericUnit);
    }

    /**
     * @param text The text
     * @return Whether the text is an optional minus sign and digits, with at most one decimal point between digits
     */
    static boolean isPlainDecimal(String text) {
        int len = text.length();
        int start = len > 0 && text.charAt(0) == '-' ? 1 : 0;
        if (start == len) {
            return false;
        }
        boolean dot = false;
        for (int i = start; i < len; i++) {
            char c = text.charAt(i);
            if (c == '.' && !dot && i > start && i < len - 1) {
                dot = true;
            } else if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private T fromDecimal(BigDecimal raw, SerdeConfiguration.NumericTimeUnit unit) {
        BigDecimal s = switch (unit) {
            case LEGACY -> throw new AssertionError("Should be replaced in constructor");
            case SECONDS -> raw;
            case MILLISECONDS -> raw.scaleByPowerOfTen(-3);
            case NANOSECONDS -> raw.scaleByPowerOfTen(-9);
        };
        s = s.setScale(9, RoundingMode.DOWN);
        return fromNanos(s.longValue(), s.remainder(BigDecimal.ONE).unscaledValue().intValueExact());
    }

    @Override
    final void serialize0(Encoder encoder, T value) throws IOException {
        switch (writeShape) {
            case STRING -> super.serialize0(encoder, value);
            case INTEGER -> {
                switch (numericUnit) {
                    case LEGACY -> throw new AssertionError("Should be replaced in constructor");
                    case SECONDS -> encoder.encodeLong(getSecondPart(value));
                    case MILLISECONDS -> encoder.encodeLong(getSecondPart(value) * 1000L + TimeUnit.NANOSECONDS.toMillis(getNanoPart(value)));
                    // this can go out of bounds of long
                    case NANOSECONDS ->
                        encoder.encodeBigInteger(BigInteger.valueOf(getSecondPart(value)).multiply(NS_FACTOR).add(BigInteger.valueOf(getNanoPart(value))));
                    default -> throw new AssertionError();
                }
            }
            case DECIMAL -> {
                BigDecimal s = BigDecimal.valueOf(getSecondPart(value)).add(BigDecimal.valueOf(getNanoPart(value), 9));
                switch (numericUnit) {
                    case LEGACY -> throw new AssertionError("Should be replaced in constructor");
                    case SECONDS -> encoder.encodeBigDecimal(s);
                    case MILLISECONDS -> encoder.encodeBigDecimal(s.scaleByPowerOfTen(3));
                    case NANOSECONDS -> encoder.encodeBigInteger(s.unscaledValue());
                    default -> throw new AssertionError();
                }
            }
            default -> throw new AssertionError();
        }
    }

    private static SerdeConfiguration.NumericTimeUnit normalizeNumericUnit(SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                          SerdeConfiguration.NumericTimeUnit legacyUnit) {
        return numericUnit == SerdeConfiguration.NumericTimeUnit.LEGACY ? legacyUnit : numericUnit;
    }
}
