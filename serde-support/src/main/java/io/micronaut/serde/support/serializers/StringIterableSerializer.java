/*
 * Copyright 2017-2022 original authors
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
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import org.jspecify.annotations.Nullable;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.exceptions.path.ReferencePath;

import java.io.IOException;
import java.util.Collection;
import java.util.List;

/**
 * The String iterable serializer.
 *
 * @author Denis Stepanov
 */
@Internal
final class StringIterableSerializer extends AbstractIterableSerializer<String> {

    static final StringIterableSerializer INSTANCE = new StringIterableSerializer();

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Iterable<String>> type, Iterable<String> values) throws IOException {
        final Encoder childEncoder = encoder.encodeArray(type);
        if (isDirectIndexedList(values)) {
            serializeIndexedList(childEncoder, type, (List<String>) values);
        } else {
            serializeIterable(childEncoder, type, values);
        }
        childEncoder.finishStructure();
    }

    private static void serializeIndexedList(Encoder childEncoder, Argument<? extends Iterable<String>> type, List<String> list) throws IOException {
        int index = 0;
        try {
            int size = list.size();
            for (; index < size; index++) {
                encodeStringElement(childEncoder, list.get(index));
            }
        } catch (SerdeException e) {
            e.getPath().add(ReferencePath.ofCollection(list.getClass(), type, index));
            throw e;
        }
    }

    private static void serializeIterable(Encoder childEncoder, Argument<? extends Iterable<String>> type, Iterable<String> values) throws IOException {
        int index = 0;
        try {
            for (String value : values) {
                encodeStringElement(childEncoder, value);
                index++;
            }
        } catch (SerdeException e) {
            e.getPath().add(ReferencePath.ofCollection(values.getClass(), type, index));
            throw e;
        }
    }

    private static void encodeStringElement(Encoder childEncoder, @Nullable String value) throws IOException {
        if (value == null) {
            childEncoder.encodeNull();
        } else {
            childEncoder.encodeString(value);
        }
    }

    @Override
    public boolean isEmpty(EncoderContext context, @Nullable Iterable<String> value) {
        if (value == null) {
            return true;
        }
        if (value instanceof Collection<?> collection) {
            return collection.isEmpty();
        } else {
            return !value.iterator().hasNext();
        }
    }

    @Override
    public boolean isAbsent(EncoderContext context, @Nullable Iterable<String> value) {
        return value == null;
    }

}
