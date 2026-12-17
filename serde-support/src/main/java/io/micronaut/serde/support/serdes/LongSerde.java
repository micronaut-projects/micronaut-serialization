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

import org.jspecify.annotations.Nullable;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.support.SerdeRegistrar;
import io.micronaut.serde.support.util.DecoderValueKind;
import io.micronaut.serde.util.BuiltInScalarSerializer;

import java.io.IOException;
import java.util.Arrays;

final class LongSerde implements SerdeRegistrar<Long>, NumberSerde<Long>, DecoderValueKind.Provider, BuiltInScalarSerializer {
    @Override
    public Long deserialize(Decoder decoder,
                            DecoderContext decoderContext,
                            Argument<? super Long> type) throws IOException {
        return decoder.decodeLong();
    }

    @Override
    public @Nullable Long deserializeNullable(Decoder decoder, DecoderContext context, Argument<? super Long> type) throws IOException {
        return decoder.decodeLongNullable();
    }

    @Override
    public DecoderValueKind decoderValueKind() {
        return DecoderValueKind.LONG;
    }

    @Override
    public void serialize(Encoder encoder,
                          EncoderContext context,
                          Argument<? extends Long> type, Long value) throws IOException {
        encoder.encodeLong(value);
    }

    @Override
    public Argument<Long> getType() {
        return Argument.of(Long.class);
    }

    @Override
    public Iterable<Argument<?>> getTypes() {
        return Arrays.asList(
            getType(), Argument.LONG
        );
    }

    @Nullable
    @Override
    public Long getDefaultValue(DecoderContext context, Argument<? super Long> type) {
        return type.isPrimitive() ? 0L : null;
    }

    @Override
    public boolean isDefault(EncoderContext context, Long value) {
        return value.equals(0L);
    }
}
