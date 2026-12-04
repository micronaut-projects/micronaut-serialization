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

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.FormatConfiguration;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.support.util.SerdeFeatures;

import java.util.Set;

/**
 * Whether a numeric date/time timestamp of a property with a format is in nanoseconds, resolved as Jackson 3.3 does:
 * a {@code WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS} or {@code READ_DATE_TIMESTAMPS_AS_NANOSECONDS} enabled or disabled
 * on the property comes first, then the shape ({@code NUMBER_INT} means milliseconds, {@code NUMBER_FLOAT}
 * nanoseconds), then the features in use.
 *
 * <p>A timestamp in nanoseconds is a decimal number of seconds, or a fraction of a second in nanoseconds. A timestamp
 * that is not is an integer number of milliseconds, or a fraction of a second in milliseconds.</p>
 *
 * @since 3.3.0
 */
final class TemporalTimestamps {

    private TemporalTimestamps() {
    }

    /**
     * @param type     The type, with the annotations of the property
     * @param format   The format
     * @param features The serialization features in use
     * @return Whether a timestamp is written in nanoseconds
     */
    static boolean writeNanoseconds(Argument<?> type,
                                    FormatConfiguration format,
                                    Set<SerializationConfiguration.Feature> features) {
        AnnotationMetadata metadata = type.getAnnotationMetadata();
        SerializationConfiguration.Feature feature = SerializationConfiguration.Feature.WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS;
        if (SerdeFeatures.serializationFeaturesWith(metadata).contains(feature)) {
            return true;
        }
        if (SerdeFeatures.serializationFeaturesWithout(metadata).contains(feature)) {
            return false;
        }
        return switch (format.shape()) {
            case NUMBER_INT -> false;
            case NUMBER_FLOAT -> true;
            default -> features.contains(feature);
        };
    }

    /**
     * @param type     The type, with the annotations of the property
     * @param format   The format
     * @param features The deserialization features in use
     * @return Whether a timestamp is read in nanoseconds
     */
    static boolean readNanoseconds(Argument<?> type,
                                   FormatConfiguration format,
                                   Set<DeserializationConfiguration.Feature> features) {
        AnnotationMetadata metadata = type.getAnnotationMetadata();
        DeserializationConfiguration.Feature feature = DeserializationConfiguration.Feature.READ_DATE_TIMESTAMPS_AS_NANOSECONDS;
        if (SerdeFeatures.deserializationFeaturesWith(metadata).contains(feature)) {
            return true;
        }
        if (SerdeFeatures.deserializationFeaturesWithout(metadata).contains(feature)) {
            return false;
        }
        return switch (format.shape()) {
            case NUMBER_INT -> false;
            case NUMBER_FLOAT -> true;
            default -> features.contains(feature);
        };
    }
}
