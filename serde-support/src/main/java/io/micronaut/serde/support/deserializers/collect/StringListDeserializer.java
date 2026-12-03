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
package io.micronaut.serde.support.deserializers.collect;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.FormattedDeserializer;
import io.micronaut.serde.FormatConfiguration;
import io.micronaut.serde.KeysAwareDecoder;
import io.micronaut.serde.UpdatingDeserializer;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.exceptions.path.ReferencePath;
import io.micronaut.serde.support.DeserializerRegistrar;
import io.micronaut.serde.support.serdes.SingleElementArraySerde;
import io.micronaut.serde.support.util.ObjectShapeSerdeHelper;

import java.io.IOException;
import java.util.ArrayList;

/**
 * A specific collection of String.
 *
 * @author Denis Stepanov
 */
@Internal
final class StringListDeserializer implements FormattedDeserializer<ArrayList<String>>, UpdatingDeserializer<ArrayList<String>>, DeserializerRegistrar<ArrayList<String>> {
    private static final int INITIAL_CAPACITY = 16;

    @Override
    public ArrayList<String> deserialize(Decoder decoder, DecoderContext context, Argument<? super ArrayList<String>> type) throws IOException {
        ArrayList<String> collection = new ArrayList<>(INITIAL_CAPACITY);
        deserializeInto(decoder, context, type, collection);
        return collection;
    }

    @Override
    public void deserializeInto(Decoder decoder,
                                DecoderContext context,
                                Argument<? super ArrayList<String>> type,
                                ArrayList<String> value) throws IOException {
        if (decoder instanceof KeysAwareDecoder keysAwareDecoder && keysAwareDecoder.decodeStringListInto(value, type)) {
            return;
        }
        final Decoder arrayDecoder = decoder.decodeArray();
        int index = 0;
        try {
            while (arrayDecoder.hasNextArrayValue()) {
                value.add(arrayDecoder.decodeStringNullable());
                index++;
            }
        } catch (SerdeException e) {
            e.getPath().add(ReferencePath.ofCollection(value.getClass(), type, index));
            throw e;
        }
        arrayDecoder.finishStructure();
    }

    @Override
    public ArrayList<String> getDefaultValue(DecoderContext context, Argument<? super ArrayList<String>> type) {
        return new ArrayList<>();
    }

    @Override
    public Deserializer<ArrayList<String>> createSpecific(DecoderContext context,
                                                          Argument<? super ArrayList<String>> type) {
        return SingleElementArraySerde.acceptSingleValueAsArray(this, context);
    }

    @Override
    public Deserializer<ArrayList<String>> createSpecific(DecoderContext context,
                                                                   Argument<? super ArrayList<String>> type,
                                                                   FormatConfiguration format) throws SerdeException {
        if (format.shape().isPojoShape()) {
            return ObjectShapeSerdeHelper.objectDeserializer(context, type);
        }
        return SingleElementArraySerde.acceptSingleValueAsArray(this, context);
    }

    @Override
    public Argument<ArrayList<String>> getType() {
        return (Argument) Argument.of(ArrayList.class, String.class);
    }
}
