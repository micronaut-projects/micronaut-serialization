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
import io.micronaut.serde.FormatConfiguration;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.support.SerdeRegistrar;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalQuery;
import java.util.Set;

/**
 * Serde used for {@link java.time.Instant}.
 *
 * @since 1.0.0
 */
public final class InstantSerde extends NumericSupportTemporalSerde<Instant> implements TemporalSerde<Instant>, SerdeRegistrar<Instant> {

    private static final TemporalQuery<Instant> QUERY = Instant::from;

    public InstantSerde(SerdeConfiguration configuration) {
        this(
            stringFormatter(configuration),
            configuration.getTimeWriteShape(),
            configuration.getNumericTimeUnit()
        );
    }

    private InstantSerde(DateTimeFormatter stringFormatter,
                         SerdeConfiguration.TimeShape writeShape,
                         SerdeConfiguration.NumericTimeUnit numericUnit) {
        this(stringFormatter, writeShape, numericUnit, numericUnit);
    }

    private InstantSerde(DateTimeFormatter stringFormatter,
                         SerdeConfiguration.TimeShape writeShape,
                         SerdeConfiguration.NumericTimeUnit numericUnit,
                         SerdeConfiguration.NumericTimeUnit integerUnit) {
        super(
            stringFormatter,
            DateTimeFormatter.ISO_INSTANT,
            SerdeConfiguration.NumericTimeUnit.MILLISECONDS,
            writeShape,
            numericUnit,
            integerUnit
        );
    }

    @Override
    public TemporalQuery<Instant> query() {
        return QUERY;
    }

    @Override
    @Nullable String formatIso(Instant value) {
        return IsoTemporalFormat.formatInstant(value);
    }

    @Override
    @Nullable Instant parseIso(String text) {
        return IsoTemporalFormat.parseInstant(text);
    }

    @Override
    protected long getSecondPart(Instant value) {
        return value.getEpochSecond();
    }

    @Override
    protected int getNanoPart(Instant value) {
        return value.getNano();
    }

    @Override
    protected Instant fromNanos(long seconds, int nanos) {
        return Instant.ofEpochSecond(seconds, nanos);
    }

    @Override
    protected DefaultFormattedTemporalSerde<Instant> createSpecific(DateTimeFormatter stringFormatter,
                                                                    SerdeConfiguration.TimeShape timeWriteShape,
                                                                    SerdeConfiguration.NumericTimeUnit numericUnit) {
        return new InstantSerde(stringFormatter, timeWriteShape, numericUnit);
    }

    @Override
    DefaultFormattedTemporalSerde<Instant> createSpecificForDeserialization(DateTimeFormatter stringFormatter,
                                                                            SerdeConfiguration.TimeShape timeWriteShape,
                                                                            SerdeConfiguration.NumericTimeUnit numericUnit,
                                                                            SerdeConfiguration.NumericTimeUnit integerUnit,
                                                                            FormatConfiguration format,
                                                                            Set<DeserializationConfiguration.Feature> features) {
        return new InstantSerde(stringFormatter, timeWriteShape, numericUnit, integerUnit);
    }

    @Override
    public Argument<Instant> getType() {
        return Argument.of(Instant.class);
    }

    private static DateTimeFormatter stringFormatter(SerdeConfiguration configuration) {
        if (configuration.isWriteDateTimesAsStrictIJson()) {
            return StrictIJsonDateTimeFormat.FORMATTER;
        }
        return createFormatter(configuration).orElse(DateTimeFormatter.ISO_INSTANT);
    }
}
