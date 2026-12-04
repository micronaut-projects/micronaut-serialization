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
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.SerdeRegistrar;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;

@Internal
final class DurationSerde implements FormattedSerde<Duration>, SerdeRegistrar<Duration> {
    private final boolean writeAsString;
    /**
     * {@code null} for a number of nanoseconds; otherwise, as Jackson 3.3 does with
     * {@code @JsonFormat(shape = NUMBER_INT)}, whether a duration is a decimal number of seconds rather than an integer
     * number of milliseconds.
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
        if (format.shape() == FormatConfiguration.Shape.NUMBER_INT) {
            return new DurationSerde(false, TemporalTimestamps.writeNanoseconds(type, format, context.getFeatures()));
        }
        return createSpecific(format);
    }

    @Override
    public Deserializer<Duration> createSpecific(DecoderContext context,
                                                 Argument<? super Duration> type,
                                                 FormatConfiguration format) throws SerdeException {
        if (format.shape() == FormatConfiguration.Shape.NUMBER_INT) {
            return new DurationSerde(false, TemporalTimestamps.readNanoseconds(type, format, context.getFeatures()));
        }
        return createSpecific(format);
    }

    private DurationSerde createSpecific(FormatConfiguration format) {
        return switch (format.shape()) {
            case STRING -> new DurationSerde(true, null);
            case NUMBER, NUMBER_FLOAT -> new DurationSerde(false, null);
            default -> this;
        };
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
        String text = decoder.decodeString();
        if (IsoTemporalFormat.isPlainInteger(text, IsoTemporalFormat.MAX_LONG_DIGITS)) {
            long value = Long.parseLong(text);
            return timestampNanoseconds ? Duration.ofSeconds(value) : Duration.ofMillis(value);
        }
        if (NumericSupportTemporalSerde.isPlainDecimal(text)) {
            BigDecimal seconds = new BigDecimal(text).setScale(9, RoundingMode.DOWN);
            return Duration.ofSeconds(seconds.longValue(), seconds.remainder(BigDecimal.ONE).unscaledValue().intValueExact());
        }
        return Duration.parse(text);
    }

    @Override
    public Argument<Duration> getType() {
        return Argument.of(Duration.class);
    }
}
