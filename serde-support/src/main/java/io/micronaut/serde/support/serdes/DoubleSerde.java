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
import org.jspecify.annotations.Nullable;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.support.SerdeRegistrar;
import io.micronaut.serde.support.util.DecoderValueKind;
import io.micronaut.serde.util.BuiltInFloatingPointSerializer;

import java.io.IOException;
import java.util.Arrays;

@Internal
final class DoubleSerde implements SerdeRegistrar<Double>, NumberSerde<Double>, DecoderValueKind.Provider, BuiltInFloatingPointSerializer {

    @Override
    public Double deserialize(Decoder decoder,
                              DecoderContext decoderContext,
                              Argument<? super Double> type) throws IOException {
        return decoder.decodeDouble();
    }

    @Override
    public @Nullable Double deserializeNullable(Decoder decoder, DecoderContext context, Argument<? super Double> type) throws IOException {
        return decoder.decodeDoubleNullable();
    }

    @Override
    public DecoderValueKind decoderValueKind() {
        return DecoderValueKind.DOUBLE;
    }

    @Override
    public void serialize(Encoder encoder,
                          EncoderContext context,
                          Argument<? extends Double> type, Double value) throws IOException {
        encoder.encodeDouble(value);
    }

    @Override
    public boolean writesFloatingPoint() {
        return true;
    }

    @Override
    public boolean isDefault(EncoderContext context, Double value) {
        return value.equals(0D);
    }

    @Override
    public Argument<Double> getType() {
        return Argument.of(Double.class);
    }

    @Override
    public Iterable<Argument<?>> getTypes() {
        return Arrays.asList(
            getType(), Argument.DOUBLE
        );
    }

    @Nullable
    @Override
    public Double getDefaultValue(DecoderContext context, Argument<? super Double> type) {
        return type.isPrimitive() ? 0D : null;
    }
}
