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
package io.micronaut.serde.support.util;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.GenericPlaceholder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.DeserializerLocator;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.SerializerLocator;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.util.DocumentContextTracker;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The specific serdes a mapper creates for the documents it reads and writes, kept for the next
 * documents when creating them did not bind them to the document.
 *
 * @since 3.3
 */
@Internal
public final class SpecificSerdeCache {

    private static final int MAX_CACHED_SERDES = 256;

    private final TypeTable<Serializer<?>> serializers = new TypeTable<>();
    private final TypeTable<Deserializer<?>> deserializers = new TypeTable<>();

    /**
     * Finds the specific serializer of a type.
     *
     * @param context The context of the document
     * @param type    The type
     * @param <T>     The type
     * @return The specific serializer
     * @throws SerdeException If no serializer is found
     */
    public <T> Serializer<T> findSerializer(Serializer.EncoderContext context, Argument<T> type) throws SerdeException {
        return findSerializer(context, context, type);
    }

    /**
     * Finds the specific serializer of a type, looked up in the given locator, such as the registry of
     * the mapper, when it is not cached.
     *
     * @param locator The locator of the serializer
     * @param context The context of the document
     * @param type    The type
     * @param <T>     The type
     * @return The specific serializer
     * @throws SerdeException If no serializer is found
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public <T> Serializer<T> findSerializer(SerializerLocator locator, Serializer.EncoderContext context, Argument<T> type) throws SerdeException {
        boolean cacheable = !type.isTypeVariable() && isCacheable(type);
        if (cacheable) {
            Serializer<?> serializer = serializers.get(type);
            if (serializer != null) {
                return (Serializer<T>) serializer;
            }
        }
        Serializer<? super T> found = locator.findSerializer(type);
        // A locator other than the context, such as a registry that overrides some serdes, is cached only
        // when the context finds the same serde, so that the context could tell whether it is bound
        cacheable = cacheable && (locator == context || sameSerializer(context, type, found));
        Serializer<T> serializer = (Serializer<T>) found.createSpecific(context, type);
        if (cacheable && !DocumentContextTracker.isDocumentBound(context) && !BeanInitializations.isActive()) {
            serializers.putIfAbsent(type, serializer);
        }
        return serializer;
    }

    /**
     * Finds the specific deserializer of a type.
     *
     * @param context The context of the document
     * @param type    The type
     * @param <T>     The type
     * @return The specific deserializer
     * @throws SerdeException If no deserializer is found
     */
    public <T> Deserializer<T> findDeserializer(Deserializer.DecoderContext context, Argument<T> type) throws SerdeException {
        return findDeserializer(context, context, type);
    }

    /**
     * Finds the specific deserializer of a type, looked up in the given locator, such as the registry of
     * the mapper, when it is not cached.
     *
     * @param locator The locator of the deserializer
     * @param context The context of the document
     * @param type    The type
     * @param <T>     The type
     * @return The specific deserializer
     * @throws SerdeException If no deserializer is found
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public <T> Deserializer<T> findDeserializer(DeserializerLocator locator, Deserializer.DecoderContext context, Argument<T> type) throws SerdeException {
        boolean cacheable = !type.isTypeVariable() && isCacheable(type);
        if (cacheable) {
            Deserializer<?> deserializer = deserializers.get(type);
            if (deserializer != null) {
                return (Deserializer<T>) deserializer;
            }
        }
        Deserializer<? extends T> found = locator.findDeserializer(type);
        // A locator other than the context, such as a registry that overrides some serdes, is cached only
        // when the context finds the same serde, so that the context could tell whether it is bound
        cacheable = cacheable && (locator == context || sameDeserializer(context, type, found));
        Deserializer<T> deserializer = (Deserializer<T>) found.createSpecific(context, type);
        if (cacheable && !DocumentContextTracker.isDocumentBound(context) && !BeanInitializations.isActive()) {
            deserializers.putIfAbsent(type, deserializer);
        }
        return deserializer;
    }

    /**
     * The number of cached serializers and deserializers.
     *
     * @return The size
     */
    public int size() {
        return serializers.size() + deserializers.size();
    }

    private static <T> boolean sameSerializer(Serializer.EncoderContext context,
                                              Argument<T> type,
                                              Serializer<? super T> found) {
        try {
            return context.findSerializer(type) == found;
        } catch (SerdeException e) {
            return false;
        }
    }

    private static <T> boolean sameDeserializer(Deserializer.DecoderContext context,
                                                Argument<T> type,
                                                Deserializer<? extends T> found) {
        try {
            return context.findDeserializer(type) == found;
        } catch (SerdeException e) {
            return false;
        }
    }

    /**
     * The equality of arguments ignores their annotations, which can change the serde, so only
     * types without annotations are cached.
     *
     * @param type The type
     * @return Whether the serde of the type can be cached by the type
     */
    private static boolean isCacheable(Argument<?> type) {
        // A type variable equals the concrete argument of its type, but is serialized by runtime type, so the root
        // argument of a call is not cached when it is one (see the callers). The type parameters of an argument such as
        // Argument.of(ArrayList.class, Integer.class) are type variables bound to concrete types, and stay cacheable.
        if (!type.getAnnotationMetadata().isEmpty()) {
            return false;
        }
        for (Argument<?> typeParameter : type.getTypeParameters()) {
            if (!isCacheable(typeParameter)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The serdes by type, compared as {@link Argument#equalsType(Argument)} does. The equality of arguments
     * also compares their names, which the serde does not depend on; the name of an argument created without
     * one is computed on every call with a new argument, with allocations. Lookups don't allocate: the table
     * is an open-addressing array, copied on each addition, which stops at {@link #MAX_CACHED_SERDES}.
     *
     * @param <V> The serde type
     */
    private static final class TypeTable<V> {
        private static final int CAPACITY = MAX_CACHED_SERDES * 2;

        // copied on write: a published array is never modified, so a volatile reference to it is enough
        @SuppressWarnings("java:S3077")
        private volatile Entry<V>[] table = newTable();
        private volatile int size;

        @Nullable
        V get(Argument<?> type) {
            Entry<V>[] entries = table;
            int mask = entries.length - 1;
            for (int i = type.typeHashCode() & mask; ; i = (i + 1) & mask) {
                Entry<V> entry = entries[i];
                if (entry == null) {
                    return null;
                }
                if (entry.type == type || entry.type.equalsType(type) && samePlaceholders(entry.type, type)) {
                    return entry.value;
                }
            }
        }

        void putIfAbsent(Argument<?> type, V value) {
            // a full table is checked without the lock, so that the misses of a full table run in parallel
            if (size < MAX_CACHED_SERDES) {
                add(type, value);
            }
        }

        private synchronized void add(Argument<?> type, V value) {
            if (size >= MAX_CACHED_SERDES || get(type) != null) {
                return;
            }
            Entry<V>[] entries = table.clone();
            int mask = entries.length - 1;
            int i = type.typeHashCode() & mask;
            while (entries[i] != null) {
                i = (i + 1) & mask;
            }
            entries[i] = new Entry<>(type, value);
            size++;
            table = entries;
        }

        int size() {
            return size;
        }

        List<V> values() {
            List<V> values = new ArrayList<>();
            for (Entry<V> entry : table) {
                if (entry != null) {
                    values.add(entry.value);
                }
            }
            return values;
        }

        /**
         * Whether the type parameters of two arguments that are equal by type are generic placeholders in both
         * or in neither. {@link Argument#equalsType(Argument)} ignores it, but the element of a placeholder,
         * such as the type variable of {@code Argument.of(List.class, Animal.class)} or a wildcard, is written
         * by its runtime type, and the element of {@code Argument.listOf(Animal.class)} by its declared type.
         *
         * @param a An argument
         * @param b An argument equal to it by type
         * @return Whether their type parameters are placeholders alike
         */
        private static boolean samePlaceholders(Argument<?> a, Argument<?> b) {
            Argument<?>[] parametersA = a.getTypeParameters();
            Argument<?>[] parametersB = b.getTypeParameters();
            if (parametersA.length != parametersB.length) {
                return false;
            }
            for (int i = 0; i < parametersA.length; i++) {
                Argument<?> parameterA = parametersA[i];
                Argument<?> parameterB = parametersB[i];
                if (parameterA instanceof GenericPlaceholder<?> != parameterB instanceof GenericPlaceholder<?>
                    || !samePlaceholders(parameterA, parameterB)) {
                    return false;
                }
            }
            return true;
        }

        @SuppressWarnings("unchecked")
        private static <V> Entry<V>[] newTable() {
            return new Entry[CAPACITY];
        }

        private record Entry<V>(Argument<?> type, V value) {
        }
    }
}
