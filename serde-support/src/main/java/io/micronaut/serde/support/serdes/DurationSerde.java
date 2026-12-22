/*
 * Copyright 2017-2024 original authors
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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.FormatConfiguration;
import io.micronaut.serde.FormattedSerde;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.CoercionPolicy;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.SerdeRegistrar;
import io.micronaut.serde.support.util.ExactDecimalDecoder;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.format.DateTimeParseException;

@Internal
final class DurationSerde implements FormattedSerde<Duration>, SerdeRegistrar<Duration> {
    private static final String INVALID_DURATION = "Invalid Duration value";
    private static final String OUT_OF_RANGE = "Duration value out of range";

    private final boolean writeAsString;
    /**
     * {@code null} for a number of nanoseconds, without a numeric shape; otherwise, as Jackson 3.3 does with the
     * numeric and array shapes, whether a duration is a decimal number of seconds rather than an integer number of
     * milliseconds.
     */
    @Nullable
    private final Boolean timestampNanoseconds;

    DurationSerde(SerdeConfiguration configuration) {
        this(configuration.isWriteDurationsAsStrings(), null);
    }

    private DurationSerde(boolean writeAsString, @Nullable Boolean timestampNanoseconds) {
        this.writeAsString = writeAsString;
        this.timestampNanoseconds = timestampNanoseconds;
    }

    @Override
    public Serializer<Duration> createSpecific(EncoderContext context,
                                               Argument<? extends Duration> type,
                                               FormatConfiguration format) throws SerdeException {
        if (isTimestampShape(format)) {
            return new DurationSerde(false, TemporalTimestamps.writeNanoseconds(type, format, context.getFeatures()));
        }
        return createSpecific(format);
    }

    @Override
    public Deserializer<Duration> createSpecific(DecoderContext context,
                                                 Argument<? super Duration> type,
                                                 FormatConfiguration format) throws SerdeException {
        if (isTimestampShape(format)) {
            return new DurationSerde(false, TemporalTimestamps.readNanoseconds(type, format, context.getFeatures()));
        }
        return createSpecific(format);
    }

    /**
     * Jackson 3.3 writes a duration with a numeric or array shape as a timestamp: a decimal number of seconds, or an
     * integer number of milliseconds when the timestamp is not in nanoseconds.
     */
    private static boolean isTimestampShape(FormatConfiguration format) {
        return switch (format.shape()) {
            case NUMBER, NUMBER_INT, NUMBER_FLOAT, ARRAY -> true;
            default -> false;
        };
    }

    private DurationSerde createSpecific(FormatConfiguration format) {
        return format.shape() == FormatConfiguration.Shape.STRING ? new DurationSerde(true, null) : this;
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Duration> type, Duration value)
        throws IOException {
        if (writeAsString) {
            encoder.encodeString(value.toString());
        } else if (timestampNanoseconds == null) {
            encoder.encodeLong(value.toNanos());
        } else if (timestampNanoseconds) {
            encoder.encodeBigDecimal(BigDecimal.valueOf(value.getSeconds()).add(BigDecimal.valueOf(value.getNano(), 9)));
        } else {
            encoder.encodeLong(value.toMillis());
        }
    }

    @Override
    public Duration deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super Duration> type)
        throws IOException {
        if (writeAsString) {
            return Duration.parse(decoder.decodeString());
        }
        if (timestampNanoseconds == null) {
            return Duration.ofNanos(decoder.decodeLong());
        }
        // A decoder that gives exact decimals gives the type of the token too, so the token is read as it is and its
        // type, rather than its text, decides the unit: an integer is in milliseconds and a decimal, a BSON Decimal128
        // among them, in seconds, with its own digits, buffered or not. Any other decoder, such as one of a format
        // without number tokens of its own, gives the text of a number as a string unless its coercion policy forbids
        // it, and when the policy also lets a string be read as a number, the text is all that is needed; otherwise
        // its value is read as it is. A number in a string, which Jackson rejects, is read only if the policy lets a
        // string be read as a number.
        CoercionPolicy policy = decoder.getCoercionPolicy();
        boolean stringAsNumber = policy.isAllowed(CoercionPolicy.Coercion.STRING_AS_NUMBER);
        ExactDecimalDecoder exact = ExactDecimalDecoder.find(decoder);
        if (exact == null && stringAsNumber && policy.isAllowed(CoercionPolicy.Coercion.SCALAR_AS_STRING)) {
            return fromText(decoder, decoder.decodeString(), true);
        }
        Object value = exact != null ? exact.decodeArbitraryExactDecimal() : decoder.decodeArbitrary();
        return switch (value) {
            case Integer number -> fromInteger(number);
            case Long number -> fromInteger(number);
            case Short number -> fromInteger(number);
            case Byte number -> fromInteger(number);
            case BigInteger number -> fromInteger(decoder, number);
            case BigDecimal number -> fromSeconds(decoder, number);
            case Double number -> fromSeconds(decoder, BigDecimal.valueOf(number));
            case Float number -> fromSeconds(decoder, BigDecimal.valueOf(number.doubleValue()));
            case String text -> fromText(decoder, text, stringAsNumber);
            // another decoder's own number, such as a BSON Decimal128, by its text
            case Number number -> fromNumberText(decoder, number);
            case null, default -> throw decoder.createDeserializationException(INVALID_DURATION, value);
        };
    }

    private Duration fromText(Decoder decoder, String text, boolean numbers) throws IOException {
        // an integer of any length is an integer, so one past the long fast path is not read as a decimal of seconds
        boolean integer = IsoTemporalFormat.isPlainInteger(text, Integer.MAX_VALUE);
        if (!integer && !isDecimal(text)) {
            return parse(decoder, text);
        }
        if (!numbers) {
            throw decoder.createDeserializationException("Cannot coerce a string to a number", text);
        }
        if (!integer) {
            return fromNumberText(decoder, text);
        }
        if (text.length() <= IsoTemporalFormat.MAX_LONG_DIGITS) {
            return fromInteger(Long.parseLong(text));
        }
        return fromInteger(decoder, new BigInteger(text));
    }

    /**
     * @param text The text
     * @return Whether the text is a decimal number, as {@link NumericSupportTemporalSerde#isPlainDecimal} says,
     * optionally followed by an exponent, as {@link BigDecimal#toString()} writes one
     */
    static boolean isDecimal(String text) {
        int exponent = Math.max(text.indexOf('e'), text.indexOf('E'));
        if (exponent < 0) {
            return NumericSupportTemporalSerde.isPlainDecimal(text);
        }
        if (!NumericSupportTemporalSerde.isPlainDecimal(text.substring(0, exponent))) {
            return false;
        }
        int len = text.length();
        int i = exponent + 1;
        if (i < len && (text.charAt(i) == '+' || text.charAt(i) == '-')) {
            i++;
        }
        if (i == len) {
            return false;
        }
        for (; i < len; i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * Another decoder's own number, such as a BSON Decimal128, is a decimal number of seconds, as a {@link BigDecimal}
     * is.
     */
    private static Duration fromNumberText(Decoder decoder, Number number) throws IOException {
        return fromNumberText(decoder, number.toString());
    }

    private static Duration fromNumberText(Decoder decoder, String text) throws IOException {
        BigDecimal seconds;
        try {
            seconds = new BigDecimal(text);
        } catch (NumberFormatException e) {
            // such as an exponent out of the range of an int
            throw decoder.createDeserializationException(INVALID_DURATION, text);
        }
        return fromSeconds(decoder, seconds);
    }

    private Duration fromInteger(Decoder decoder, BigInteger value) throws IOException {
        if (value.bitLength() >= Long.SIZE) {
            throw decoder.createDeserializationException(OUT_OF_RANGE, value);
        }
        return fromInteger(value.longValue());
    }

    private Duration fromInteger(long value) {
        return Boolean.TRUE.equals(timestampNanoseconds) ? Duration.ofSeconds(value) : Duration.ofMillis(value);
    }

    private static Duration fromSeconds(Decoder decoder, BigDecimal value) throws IOException {
        if (value.signum() == 0) {
            return Duration.ZERO;
        }
        // a long has at most 19 digits, so a value with more before the point is out of range, and is not scaled first
        if ((long) value.precision() - value.scale() > 19) {
            throw decoder.createDeserializationException(OUT_OF_RANGE, value);
        }
        // a value with no digit before the ninth decimal place is less than a nanosecond and truncates to zero, and is
        // not scaled first either: an exponent such as 1e-2147483647 would make the scaling divide by a huge power of ten
        if ((long) value.precision() - value.scale() <= -9) {
            return Duration.ZERO;
        }
        try {
            BigDecimal seconds = value.setScale(9, RoundingMode.DOWN);
            return Duration.ofSeconds(seconds.toBigInteger().longValueExact(),
                seconds.remainder(BigDecimal.ONE).unscaledValue().intValueExact());
        } catch (ArithmeticException e) {
            throw decoder.createDeserializationException(OUT_OF_RANGE, value);
        }
    }

    private static Duration parse(Decoder decoder, String text) throws IOException {
        try {
            return Duration.parse(text);
        } catch (DateTimeParseException e) {
            throw decoder.createDeserializationException(INVALID_DURATION, text);
        }
    }

    @Override
    public Argument<Duration> getType() {
        return Argument.of(Duration.class);
    }
}
