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
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.SerdeRegistrar;
import io.micronaut.serde.support.util.SerdeFeatures;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Month;
import java.time.format.DateTimeFormatter;

/**
 * Serde mapping for {@link Month}.
 */
@Internal
final class MonthSerde implements FormattedSerde<Month>, SerdeRegistrar<Month> {
    private static final Argument<Month> ARGUMENT = Argument.of(Month.class);

    @Nullable
    private final DateTimeFormatter formatter;
    private final boolean arrayShape;
    private final boolean nameShape;
    private final boolean caseInsensitive;

    MonthSerde() {
        this(null, false, false, false);
    }

    /**
     * @param formatter       The formatter of a pattern
     * @param arrayShape      Whether the month is in an array
     * @param nameShape       Whether the month is written by its name, as Jackson 3.3 does with
     *                        {@code @JsonFormat(shape = STRING)} and no pattern
     * @param caseInsensitive Whether a name is read in any case, as Jackson 3.3 does with
     *                        {@link DeserializationConfiguration.Feature#ACCEPT_CASE_INSENSITIVE_VALUES}
     */
    private MonthSerde(@Nullable DateTimeFormatter formatter, boolean arrayShape, boolean nameShape, boolean caseInsensitive) {
        this.formatter = formatter;
        this.arrayShape = arrayShape;
        this.nameShape = nameShape;
        this.caseInsensitive = caseInsensitive;
    }

    @Override
    public Serializer<Month> createSpecific(EncoderContext context, Argument<? extends Month> type) {
        context = SerdeFeatures.withFeatures(context, type.getAnnotationMetadata());
        FormatConfiguration format = FormatConfiguration.from(type.getAnnotationMetadata());
        return format == null ? this : createSpecific(context, type, format);
    }

    @Override
    public Serializer<Month> createSpecific(EncoderContext context,
                                            Argument<? extends Month> type,
                                            FormatConfiguration format) {
        return createSpecific(format, false);
    }

    @Override
    public Deserializer<Month> createSpecific(DecoderContext context, Argument<? super Month> type)
        throws SerdeException {
        context = SerdeFeatures.withFeatures(context, type.getAnnotationMetadata());
        FormatConfiguration format = FormatConfiguration.from(type.getAnnotationMetadata());
        if (format != null) {
            return createSpecific(context, type, format);
        }
        boolean specificCaseInsensitive = caseInsensitive(context);
        return specificCaseInsensitive == caseInsensitive
            ? this
            : new MonthSerde(formatter, arrayShape, nameShape, specificCaseInsensitive);
    }

    @Override
    public Deserializer<Month> createSpecific(DecoderContext context,
                                              Argument<? super Month> type,
                                              FormatConfiguration format) throws SerdeException {
        return createSpecific(format, caseInsensitive(context));
    }

    private static boolean caseInsensitive(DecoderContext context) {
        return context.getFeatures().contains(DeserializationConfiguration.Feature.ACCEPT_CASE_INSENSITIVE_VALUES);
    }

    private MonthSerde createSpecific(FormatConfiguration format, boolean specificCaseInsensitive) {
        DateTimeFormatter specificFormatter = format.createDateTimeFormatter().orElse(formatter);
        return new MonthSerde(
            specificFormatter,
            TemporalArrayShapeSupport.isNumericOrArrayShape(format),
            specificFormatter == null && format.shape() == FormatConfiguration.Shape.STRING,
            specificCaseInsensitive
        );
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Month> type, Month value) throws IOException {
        if (arrayShape) {
            try (Encoder arrayEncoder = encoder.encodeArray(type)) {
                serializeScalar(arrayEncoder, value);
            }
            return;
        }
        serializeScalar(encoder, value);
    }

    @Override
    public Month deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super Month> type) throws IOException {
        if (arrayShape) {
            try (Decoder arrayDecoder = decoder.decodeArray(formatter == null ? Argument.INT : Argument.STRING)) {
                Month value = deserializeScalar(arrayDecoder);
                if (arrayDecoder.hasNextArrayValue()) {
                    throw decoder.createDeserializationException("Expected Month array with one value", null);
                }
                return value;
            }
        }
        return deserializeScalar(decoder);
    }

    @Override
    public Argument<Month> getType() {
        return ARGUMENT;
    }

    private void serializeScalar(Encoder encoder, Month value) throws IOException {
        if (nameShape) {
            encoder.encodeString(value.name());
        } else if (formatter == null) {
            encoder.encodeInt(value.getValue());
        } else {
            encoder.encodeString(formatter.format(value));
        }
    }

    private Month deserializeScalar(Decoder decoder) throws IOException {
        if (formatter != null) {
            String value = decoder.decodeString();
            try {
                return Month.from(formatter.parse(value));
            } catch (DateTimeException e) {
                throw decoder.createDeserializationException("Invalid Month value", value);
            }
        }
        // As in Jackson 3.3, a month without a pattern is read from its number or its name, whatever the shape.
        // Every decoder gives the text of a number as a string, unless its coercion policy forbids it; such a
        // decoder reads the number or string token as it is.
        if (decoder.getCoercionPolicy().isAllowed(CoercionPolicy.Coercion.SCALAR_AS_STRING)) {
            return month(decoder, decoder.decodeString());
        }
        Object value = decoder.decodeArbitrary();
        if (value instanceof String text) {
            return month(decoder, text);
        }
        if (value instanceof Number number) {
            return month(decoder, number);
        }
        throw decoder.createDeserializationException("Invalid Month value", value);
    }

    private static Month month(Decoder decoder, Number number) throws IOException {
        int value;
        try {
            BigDecimal decimal = switch (number) {
                case BigDecimal exact -> exact;
                case BigInteger integer -> new BigDecimal(integer);
                case Double ignored -> BigDecimal.valueOf(number.doubleValue());
                case Float ignored -> BigDecimal.valueOf(number.doubleValue());
                case Integer whole -> BigDecimal.valueOf(whole);
                case Long whole -> BigDecimal.valueOf(whole);
                case Short whole -> BigDecimal.valueOf(whole);
                case Byte whole -> BigDecimal.valueOf(whole);
                // another decoder's own number, such as a BSON Decimal128, by its text
                default -> new BigDecimal(number.toString());
            };
            value = decimal.intValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw decoder.createDeserializationException("Invalid Month value", number);
        }
        return month(decoder, value);
    }

    private Month month(Decoder decoder, String value) throws IOException {
        try {
            return month(decoder, Integer.parseInt(value));
        } catch (NumberFormatException ignored) {
            // Fall through to enum-name handling.
        }
        for (Month month : Month.values()) {
            String name = month.name();
            if (caseInsensitive ? name.equalsIgnoreCase(value) : name.equals(value)) {
                return month;
            }
        }
        throw decoder.createDeserializationException("Invalid Month value", value);
    }

    private static Month month(Decoder decoder, int value) throws IOException {
        try {
            return Month.of(value);
        } catch (DateTimeException e) {
            throw decoder.createDeserializationException("Month number outside 1-12 range", value);
        }
    }
}
