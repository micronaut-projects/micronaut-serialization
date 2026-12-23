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
import io.micronaut.serde.Serializer;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.exceptions.path.ReferencePath;
import io.micronaut.serde.util.GeneratedElementsSerializer;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Customized iterable serializer.
 *
 * @param <T> The type
 * @author Denis Stepanov
 * @since 1.0
 */
@Internal
final class CustomizedIterableSerializer<T> extends AbstractIterableSerializer<T> {

    private final Argument<T> generic;
    private final Serializer<? super T> componentSerializer;
    private final @Nullable GeneratedElementsSerializer<? super T> elementsSerializer;

    @SuppressWarnings("unchecked")
    CustomizedIterableSerializer(Argument<T> generic, Serializer<? super T> componentSerializer) {
        this.generic = generic;
        this.componentSerializer = componentSerializer;
        this.elementsSerializer = componentSerializer instanceof GeneratedElementsSerializer<?> generated
            ? (GeneratedElementsSerializer<? super T>) generated : null;
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Iterable<T>> type, Iterable<T> value)
        throws IOException {
        try (Encoder array = encoder.encodeArray(type)) {
            if (elementsSerializer != null) {
                Iterator<T> elements = isDirectIndexedList(value) ? new IndexedElements<>((List<T>) value) : value.iterator();
                elementsSerializer.serializeElements(array, context, type, generic, value, elements);
            } else if (isDirectIndexedList(value)) {
                serializeIndexedList(array, context, type, (List<T>) value);
            } else {
                serializeIterable(array, context, type, value);
            }
        }
    }

    private void serializeIndexedList(Encoder array, EncoderContext context, Argument<? extends Iterable<T>> type, List<T> list)
        throws IOException {
        int index = 0;
        try {
            int size = list.size();
            for (; index < size; index++) {
                serializeElement(array, context, list.get(index));
            }
        } catch (SerdeException e) {
            e.getPath().add(ReferencePath.ofCollection(list.getClass(), type, index));
            throw e;
        }
    }

    private void serializeIterable(Encoder array, EncoderContext context, Argument<? extends Iterable<T>> type, Iterable<T> value)
        throws IOException {
        int index = 0;
        try {
            for (T t : value) {
                serializeElement(array, context, t);
                index++;
            }
        } catch (SerdeException e) {
            e.getPath().add(ReferencePath.ofCollection(value.getClass(), type, index));
            throw e;
        }
    }

    private void serializeElement(Encoder array, EncoderContext context, @Nullable T t) throws IOException {
        if (t == null) {
            array.encodeNull();
        } else {
            componentSerializer.serialize(array, context, generic, t);
        }
    }

    @Override
    public boolean isEmpty(EncoderContext context, @Nullable Iterable<T> value) {
        if (value == null) {
            return true;
        }
        if (value instanceof Collection<T> collection) {
            return collection.isEmpty();
        }
        return !value.iterator().hasNext();
    }

    @Override
    public boolean isAbsent(EncoderContext context, @Nullable Iterable<T> value) {
        return value == null;
    }

    /**
     * The elements that a list has at the start, read as {@link #serializeIndexedList} reads them: a list that grows
     * while its elements are written does not fail.
     *
     * @param <T> The type of the elements
     */
    private static final class IndexedElements<T> implements Iterator<T> {
        private final List<T> list;
        private final int size;
        private int index;

        IndexedElements(List<T> list) {
            this.list = list;
            this.size = list.size();
        }

        @Override
        public boolean hasNext() {
            return index < size;
        }

        @Override
        public T next() {
            if (index >= size) {
                throw new NoSuchElementException();
            }
            return list.get(index++);
        }
    }
}
