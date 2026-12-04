/*
 * Copyright 2017-2021 original authors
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

import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.FormatConfiguration;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.util.SerdeFeatures;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Optional;
import java.util.Set;

import static io.micronaut.serde.config.SerdeConfiguration.NumericTimeUnit.MILLISECONDS;
import static io.micronaut.serde.config.SerdeConfiguration.NumericTimeUnit.SECONDS;
import static io.micronaut.serde.config.SerdeConfiguration.TimeShape.DECIMAL;
import static io.micronaut.serde.config.SerdeConfiguration.TimeShape.INTEGER;
import static io.micronaut.serde.config.SerdeConfiguration.TimeShape.STRING;

/**
 * Super class that can be used for the default date/time formatting.
 *
 * @param <T> The temporal type
 * @author gkrocher
 */
public abstract sealed class DefaultFormattedTemporalSerde<T extends TemporalAccessor> implements TemporalSerde<T> permits LocalDateSerde, LocalDateTimeSerde, NumericSupportTemporalSerde {

    private final DateTimeFormatter stringFormatter;
    private final boolean isoFastPath;

    /**
     * @param stringFormatter The resolved string formatter
     */
    protected DefaultFormattedTemporalSerde(DateTimeFormatter stringFormatter) {
        this(stringFormatter, null);
    }

    /**
     * @param stringFormatter The resolved string formatter
     * @param isoFormatter    The JDK formatter that {@link #formatIso} and {@link #parseIso} reproduce
     */
    DefaultFormattedTemporalSerde(DateTimeFormatter stringFormatter, @Nullable DateTimeFormatter isoFormatter) {
        this.stringFormatter = stringFormatter;
        this.isoFastPath = isoFormatter != null && stringFormatter == isoFormatter;
    }

    protected static Optional<DateTimeFormatter> createFormatter(SerdeConfiguration configuration) {
        // Creates a pattern-based formatter if there is a date format configured
        return configuration.getDateFormat()
            .map(pattern -> configuration.getLocale()
                .map(locale -> DateTimeFormatter.ofPattern(pattern, locale))
                .orElseGet(() -> DateTimeFormatter.ofPattern(pattern)))
            .map(formatter -> configuration.getTimeZone()
                .map(tz -> formatter.withZone(tz.toZoneId()))
                .orElse(formatter));
    }

    private static SerdeConfiguration.TimeShape serializationTimeShape(SerdeConfiguration configuration, FormatConfiguration.Shape shape) {
        return switch (shape) {
            case STRING -> STRING;
            case NUMBER, NUMBER_FLOAT, ARRAY -> DECIMAL;
            case NUMBER_INT -> INTEGER;
            default -> configuration.getTimeWriteShape();
        };
    }

    private static SerdeConfiguration.NumericTimeUnit serializationNumericUnit(FormatConfiguration format,
                                                                               Set<SerializationConfiguration.Feature> features) {
        if (format.shape() == FormatConfiguration.Shape.NUMBER_INT) {
            return MILLISECONDS;
        }
        if (features.contains(SerializationConfiguration.Feature.WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return SECONDS;
        }
        return MILLISECONDS;
    }

    private static SerdeConfiguration.TimeShape deserializationTimeShape(SerdeConfiguration configuration, FormatConfiguration.Shape shape) {
        return switch (shape) {
            case STRING -> STRING;
            case NUMBER, NUMBER_FLOAT, ARRAY -> DECIMAL;
            case NUMBER_INT -> INTEGER;
            default -> configuration.getTimeWriteShape();
        };
    }

    private static SerdeConfiguration.NumericTimeUnit deserializationNumericUnit(FormatConfiguration format,
                                                                                 Set<DeserializationConfiguration.Feature> features) {
        if (features.contains(DeserializationConfiguration.Feature.READ_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return SECONDS;
        }
        return MILLISECONDS;
    }

    private static SerdeConfiguration.NumericTimeUnit serializationNumericUnit(SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                               Set<SerializationConfiguration.Feature> features) {
        if (features.contains(SerializationConfiguration.Feature.WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return numericUnit;
        }
        return MILLISECONDS;
    }

    private static SerdeConfiguration.NumericTimeUnit serializationNumericUnit(SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                               Set<SerializationConfiguration.Feature> features,
                                                                               Set<SerializationConfiguration.Feature> featuresWith,
                                                                               Set<SerializationConfiguration.Feature> featuresWithout) {
        if (featuresWith.contains(SerializationConfiguration.Feature.WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return SECONDS;
        }
        if (featuresWithout.contains(SerializationConfiguration.Feature.WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return MILLISECONDS;
        }
        return serializationNumericUnit(numericUnit, features);
    }

    private static SerdeConfiguration.NumericTimeUnit deserializationNumericUnit(SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                                 Set<DeserializationConfiguration.Feature> features) {
        if (features.contains(DeserializationConfiguration.Feature.READ_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return numericUnit;
        }
        return MILLISECONDS;
    }

    private static SerdeConfiguration.NumericTimeUnit deserializationNumericUnit(SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                                 Set<DeserializationConfiguration.Feature> features,
                                                                                 Set<DeserializationConfiguration.Feature> featuresWith,
                                                                                 Set<DeserializationConfiguration.Feature> featuresWithout) {
        if (featuresWith.contains(DeserializationConfiguration.Feature.READ_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return SECONDS;
        }
        if (featuresWithout.contains(DeserializationConfiguration.Feature.READ_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return MILLISECONDS;
        }
        return deserializationNumericUnit(numericUnit, features);
    }

    @Override
    public Serializer<T> createSpecific(EncoderContext context, Argument<? extends T> type) {
        Set<SerializationConfiguration.Feature> featuresWith = SerdeFeatures.serializationFeaturesWith(type.getAnnotationMetadata());
        Set<SerializationConfiguration.Feature> featuresWithout = SerdeFeatures.serializationFeaturesWithout(type.getAnnotationMetadata());
        context = context.withFeatures(featuresWith, featuresWithout);
        FormatConfiguration format = FormatConfiguration.from(type.getAnnotationMetadata());
        return format == null ? createSpecificForConfiguration(context, featuresWith, featuresWithout) : createSpecificForFormat(context, type, format);
    }

    @Override
    public Serializer<T> createSpecific(EncoderContext context,
                                        Argument<? extends T> type,
                                        FormatConfiguration format) {
        return createSpecificForFormat(context, type, format);
    }

    @Override
    public Deserializer<T> createSpecific(DecoderContext decoderContext, Argument<? super T> context) throws SerdeException {
        Set<DeserializationConfiguration.Feature> featuresWith = SerdeFeatures.deserializationFeaturesWith(context.getAnnotationMetadata());
        Set<DeserializationConfiguration.Feature> featuresWithout = SerdeFeatures.deserializationFeaturesWithout(context.getAnnotationMetadata());
        decoderContext = decoderContext.withFeatures(featuresWith, featuresWithout);
        FormatConfiguration format = FormatConfiguration.from(context.getAnnotationMetadata());
        return format == null ? createSpecificForConfiguration(decoderContext, featuresWith, featuresWithout) : createSpecificForFormat(decoderContext, context, format);
    }

    @Override
    public Deserializer<T> createSpecific(DecoderContext decoderContext,
                                          Argument<? super T> type,
                                          FormatConfiguration format) throws SerdeException {
        return createSpecificForFormat(decoderContext, type, format);
    }

    private Serializer<T> createSpecificForFormat(EncoderContext encoderContext,
                                                  Argument<? extends T> type,
                                                  FormatConfiguration format) {
        Serializer<T> specific = TemporalSerde.super.createSpecific(encoderContext, type, format);
        if (specific != this) {
            return specific;
        }
        return encoderContext.getSerdeConfiguration()
            .map(configuration -> createSpecificForSerialization(
                stringFormatter(configuration, format, encoderContext.getFeatures()),
                serializationTimeShape(configuration, format.shape()),
                serializationNumericUnit(format, encoderContext.getFeatures()),
                format,
                encoderContext.getFeatures()
            ))
            .orElse(this);
    }

    private Deserializer<T> createSpecificForFormat(DecoderContext decoderContext,
                                                    Argument<? super T> type,
                                                    FormatConfiguration format) throws SerdeException {
        Deserializer<T> specific = TemporalSerde.super.createSpecific(decoderContext, type, format);
        if (specific != this) {
            return specific;
        }
        return decoderContext.getSerdeConfiguration()
            .map(configuration -> {
                SerdeConfiguration.NumericTimeUnit numericUnit = deserializationNumericUnit(format, decoderContext.getFeatures());
                return createSpecificForDeserialization(
                    stringFormatter(configuration, format, Set.of()),
                    deserializationTimeShape(configuration, format.shape()),
                    numericUnit,
                    deserializationIntegerUnit(type, format, numericUnit),
                    format,
                    decoderContext.getFeatures()
                );
            })
            .orElse(this);
    }

    /**
     * The unit of an integer read with a format. Jackson 3.3 reads an integer with
     * {@code @JsonFormat(shape = NUMBER_INT)} in milliseconds, as it writes one, unless the property itself enables
     * {@link DeserializationConfiguration.Feature#READ_DATE_TIMESTAMPS_AS_NANOSECONDS}.
     *
     * @param type        The type
     * @param format      The format
     * @param numericUnit The unit of a decimal
     * @return The unit of an integer
     */
    private static SerdeConfiguration.NumericTimeUnit deserializationIntegerUnit(Argument<?> type,
                                                                                 FormatConfiguration format,
                                                                                 SerdeConfiguration.NumericTimeUnit numericUnit) {
        if (format.shape() != FormatConfiguration.Shape.NUMBER_INT
            || SerdeFeatures.deserializationFeaturesWith(type.getAnnotationMetadata())
                .contains(DeserializationConfiguration.Feature.READ_DATE_TIMESTAMPS_AS_NANOSECONDS)) {
            return numericUnit;
        }
        return MILLISECONDS;
    }

    private DefaultFormattedTemporalSerde<T> createSpecificForConfiguration(EncoderContext encoderContext,
                                                                            Set<SerializationConfiguration.Feature> featuresWith,
                                                                            Set<SerializationConfiguration.Feature> featuresWithout) {
        return encoderContext.getSerdeConfiguration()
            .map(configuration -> createSpecificForSerialization(
                stringFormatter(configuration, FormatConfiguration.EMPTY, encoderContext.getFeatures()),
                configuration.getTimeWriteShape(),
                serializationNumericUnit(configuration.getNumericTimeUnit(), encoderContext.getFeatures(), featuresWith, featuresWithout),
                FormatConfiguration.EMPTY,
                encoderContext.getFeatures()
            ))
            .orElse(this);
    }

    private DefaultFormattedTemporalSerde<T> createSpecificForConfiguration(DecoderContext decoderContext,
                                                                            Set<DeserializationConfiguration.Feature> featuresWith,
                                                                            Set<DeserializationConfiguration.Feature> featuresWithout) {
        return decoderContext.getSerdeConfiguration()
            .map(configuration -> createSpecificForDeserialization(
                stringFormatter(configuration),
                configuration.getTimeWriteShape(),
                deserializationNumericUnit(configuration.getNumericTimeUnit(), decoderContext.getFeatures(), featuresWith, featuresWithout),
                configuration,
                decoderContext.getFeatures()
            ))
            .orElse(this);
    }

    /**
     * Create the same serde with new configuration.
     *
     * @param configuration The new configuration
     * @return The updated serde
     */
    protected DefaultFormattedTemporalSerde<T> createSpecific(SerdeConfiguration configuration) {
        return createSpecific(
            stringFormatter(configuration),
            configuration.getTimeWriteShape(),
            configuration.getNumericTimeUnit()
        );
    }

    /**
     * Create the same serde with a new string formatter and explicit shape-derived values.
     *
     * @param stringFormatter The resolved string formatter
     * @param timeWriteShape  The time write shape
     * @param numericUnit     The numeric time unit
     * @return The updated serde
     */
    protected DefaultFormattedTemporalSerde<T> createSpecific(DateTimeFormatter stringFormatter,
                                                              SerdeConfiguration.TimeShape timeWriteShape,
                                                              SerdeConfiguration.NumericTimeUnit numericUnit) {
        return this;
    }

    /**
     * Create the same serde with a new string formatter and explicit format-derived values.
     *
     * @param stringFormatter The resolved string formatter
     * @param timeWriteShape  The time write shape
     * @param numericUnit     The numeric time unit
     * @param format          The format configuration
     * @return The updated serde
     */
    protected DefaultFormattedTemporalSerde<T> createSpecific(DateTimeFormatter stringFormatter,
                                                              SerdeConfiguration.TimeShape timeWriteShape,
                                                              SerdeConfiguration.NumericTimeUnit numericUnit,
                                                              FormatConfiguration format) {
        return createSpecific(stringFormatter, timeWriteShape, numericUnit);
    }

    /**
     * Create the same serde with serialization format-derived values.
     *
     * @param stringFormatter The resolved string formatter
     * @param timeWriteShape  The time write shape
     * @param numericUnit     The numeric time unit
     * @param format          The format configuration
     * @param features        The active serialization features
     * @return The updated serde
     */
    protected DefaultFormattedTemporalSerde<T> createSpecificForSerialization(DateTimeFormatter stringFormatter,
                                                                              SerdeConfiguration.TimeShape timeWriteShape,
                                                                              SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                              FormatConfiguration format,
                                                                              Set<SerializationConfiguration.Feature> features) {
        return createSpecific(stringFormatter, timeWriteShape, numericUnit, format);
    }

    /**
     * Create the same serde with deserialization format-derived values.
     *
     * @param stringFormatter The resolved string formatter
     * @param timeWriteShape  The time write shape
     * @param numericUnit     The numeric time unit
     * @param format          The format configuration
     * @param features        The active deserialization features
     * @return The updated serde
     */
    protected DefaultFormattedTemporalSerde<T> createSpecificForDeserialization(DateTimeFormatter stringFormatter,
                                                                                SerdeConfiguration.TimeShape timeWriteShape,
                                                                                SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                                FormatConfiguration format,
                                                                                Set<DeserializationConfiguration.Feature> features) {
        return createSpecific(stringFormatter, timeWriteShape, numericUnit, format);
    }

    /**
     * Create the same serde with deserialization format-derived values, reading an integer in its own unit.
     *
     * @param stringFormatter The resolved string formatter
     * @param timeWriteShape  The time write shape
     * @param numericUnit     The numeric time unit
     * @param integerUnit     The numeric time unit of an integer
     * @param format          The format configuration
     * @param features        The active deserialization features
     * @return The updated serde
     */
    DefaultFormattedTemporalSerde<T> createSpecificForDeserialization(DateTimeFormatter stringFormatter,
                                                                      SerdeConfiguration.TimeShape timeWriteShape,
                                                                      SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                      SerdeConfiguration.NumericTimeUnit integerUnit,
                                                                      FormatConfiguration format,
                                                                      Set<DeserializationConfiguration.Feature> features) {
        return createSpecificForDeserialization(stringFormatter, timeWriteShape, numericUnit, format, features);
    }

    /**
     * Create the same serde with deserialization configuration-derived values.
     *
     * @param stringFormatter The resolved string formatter
     * @param timeWriteShape  The time write shape
     * @param numericUnit     The numeric time unit
     * @param configuration   The serde configuration
     * @param features        The active deserialization features
     * @return The updated serde
     */
    protected DefaultFormattedTemporalSerde<T> createSpecificForDeserialization(DateTimeFormatter stringFormatter,
                                                                                SerdeConfiguration.TimeShape timeWriteShape,
                                                                                SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                                SerdeConfiguration configuration,
                                                                                Set<DeserializationConfiguration.Feature> features) {
        return createSpecific(stringFormatter, timeWriteShape, numericUnit);
    }

    @Override
    public final void serialize(Encoder encoder, EncoderContext context, Argument<? extends T> type, T value) throws IOException {
        serialize0(encoder, value);
    }

    /**
     * Serialize method, can be overridden to support numeric serialization.
     *
     * @param encoder The encoder
     * @param value   The value to serialize
     */
    void serialize0(Encoder encoder, T value) throws IOException {
        String text = isoFastPath ? formatIso(value) : null;
        encoder.encodeString(text == null ? stringFormatter.format(value) : text);
    }

    @Override
    public final T deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super T> type) throws IOException {
        String text = decoder.decodeString();
        if (isoFastPath) {
            // an ISO formatter never parses a plain number, so go to the numeric fallback without the exception
            T value = parseNumber(text);
            if (value != null) {
                return value;
            }
        }
        try {
            return parseString(text);
        } catch (DateTimeException e) {
            return deserializeFallback(e, text);
        }
    }

    /**
     * Parse a temporal string.
     *
     * @param text The text
     * @return The parsed value
     */
    T parseString(String text) {
        if (isoFastPath) {
            T value = parseIso(text);
            if (value != null) {
                return value;
            }
        }
        return stringFormatter.parse(text, query());
    }

    /**
     * Formats like the ISO formatter given to the constructor, without the formatter.
     *
     * @param value The value
     * @return The text, or {@code null} to use the formatter
     */
    @Nullable String formatIso(T value) {
        return null;
    }

    /**
     * Parses the plain shape of the ISO formatter given to the constructor, without the formatter.
     *
     * @param text The text
     * @return The value, or {@code null} to use the formatter
     */
    @Nullable T parseIso(String text) {
        return null;
    }

    /**
     * Parses a plain number the way {@link #deserializeFallback} would, when the formatter is an ISO formatter.
     *
     * @param text The text
     * @return The value, or {@code null} when the text is not a plain number
     */
    @Nullable T parseNumber(String text) {
        return null;
    }

    /**
     * Fallback to try when parsing as a timestamp fails.
     *
     * @param exc The parse exception, for rethrowing
     * @param s   The input value
     * @return The parsed value
     */
    T deserializeFallback(DateTimeException exc, String s) {
        throw exc;
    }

    private DateTimeFormatter stringFormatter(SerdeConfiguration configuration) {
        return createFormatter(configuration).orElse(defaultStringFormatter());
    }

    private DateTimeFormatter stringFormatter(SerdeConfiguration configuration,
                                              FormatConfiguration format,
                                              Set<SerializationConfiguration.Feature> features) {
        return createFormatter(configuration).orElse(defaultStringFormatter(format, features));
    }

    /**
     * @return The default formatter to use when configuration doesn't define one.
     */
    protected DateTimeFormatter defaultStringFormatter() {
        return stringFormatter;
    }

    /**
     * @param format The format configuration
     * @return The default formatter to use for this format when configuration doesn't define one.
     */
    protected DateTimeFormatter defaultStringFormatter(FormatConfiguration format) {
        return defaultStringFormatter();
    }

    /**
     * @param format   The format configuration
     * @param features The active serialization features
     * @return The default formatter to use for this format when configuration doesn't define one.
     */
    protected DateTimeFormatter defaultStringFormatter(FormatConfiguration format,
                                                       Set<SerializationConfiguration.Feature> features) {
        return defaultStringFormatter(format);
    }
}
