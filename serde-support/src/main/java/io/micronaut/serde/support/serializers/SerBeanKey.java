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
package io.micronaut.serde.support.serializers;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.support.util.SerdeArgumentConf;

import java.util.Objects;
import java.util.Set;

/**
 * The {@link SerBean} caching key.
 */
@Internal
final class SerBeanKey {
    private final SerdeConfiguration serdeConfiguration;
    private final SerializationConfiguration serializationConfiguration;
    private final Argument<?> type;
    @Nullable
    private final SerdeArgumentConf serdeArgumentConf;
    /**
     * The features of the context the bean is created with. The serializers of its properties are specialized with
     * them, so a bean that holds this one and has other features needs a bean of its own.
     */
    private final Set<SerializationConfiguration.Feature> features;
    private final int hashCode;

    public SerBeanKey(SerdeConfiguration serdeConfiguration,
                      SerializationConfiguration serializationConfiguration,
                      Argument<?> type,
                      @Nullable SerdeArgumentConf serdeArgumentConf,
                      Set<SerializationConfiguration.Feature> features) {
        this.serdeConfiguration = serdeConfiguration;
        this.serializationConfiguration = serializationConfiguration;
        this.type = type;
        this.serdeArgumentConf = serdeArgumentConf;
        this.features = features;
        this.hashCode = type.typeHashCode();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        SerBeanKey that = (SerBeanKey) o;
        return type.equalsType(that.type)
            && Objects.equals(serdeArgumentConf, that.serdeArgumentConf)
            && serializationConfiguration == that.serializationConfiguration
            && serdeConfiguration == that.serdeConfiguration
            && features.equals(that.features);
    }

    @Override
    public int hashCode() {
        return hashCode;
    }

    @SuppressWarnings("java:S1452")
    public Argument<?> getType() {
        return type;
    }
}
