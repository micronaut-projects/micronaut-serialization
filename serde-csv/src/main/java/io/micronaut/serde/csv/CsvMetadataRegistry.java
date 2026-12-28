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
package io.micronaut.serde.csv;

import io.micronaut.context.annotation.BootstrapContextCompatible;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import io.micronaut.serde.support.util.SubtypeInfo;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Micronaut DI-managed registry for CSV metadata caches.
 *
 * <p>Holds the caches that previously lived as static fields on {@link CsvHeader} and
 * {@link CsvIntrospection}, so their lifetime is bound to the application context instead of
 * the JVM, and the lookups are injectable instead of hidden behind static methods.</p>
 *
 * @since 3.3.0
 */
@Singleton
@BootstrapContextCompatible
@Internal
public class CsvMetadataRegistry {

    private static volatile @Nullable CsvMetadataRegistry current;

    // Cache keyed by registry identity + element type to prevent cross-registry header reuse.
    // WeakHashMap keys allow SerdeRegistry instances to be garbage collected when their context
    // is destroyed, preventing memory leaks.
    private final Map<SerdeRegistry, ConcurrentHashMap<Argument<?>, CsvHeader>> headerCacheByRegistry =
        Collections.synchronizedMap(new WeakHashMap<>());

    // The equality of an Argument does not cover its annotations, so the annotation is part of the key.
    private final ConcurrentHashMap<FormatKey, CsvFormatConfig> formatConfigCache = new ConcurrentHashMap<>();

    public CsvMetadataRegistry() {
        current = this;
    }

    /**
     * Returns the current DI-managed registry instance, or {@code null} when no application
     * context has initialised this bean yet.
     *
     * @return the current registry instance, or {@code null} if not yet initialised
     */
    public static @Nullable CsvMetadataRegistry instance() {
        return current;
    }

    /**
     * Resolves and caches the {@link CsvHeader} for the given element type, using the registry
     * to enumerate deserializable subtypes for heterogeneous parents.
     *
     * @param elementType The declared element type
     * @param registry    The serde registry used to enumerate subtypes
     * @return The resolved header
     */
    public CsvHeader headerFor(Argument<?> elementType, SerdeRegistry registry) {
        // Synchronize the compound computeIfAbsent since WeakHashMap is not thread-safe for
        // compound operations even when wrapped in Collections.synchronizedMap.
        synchronized (headerCacheByRegistry) {
            ConcurrentHashMap<Argument<?>, CsvHeader> cache = headerCacheByRegistry.computeIfAbsent(registry, r -> new ConcurrentHashMap<>());
            return cache.computeIfAbsent(elementType, arg -> computeHeader(arg, registry));
        }
    }

    /**
     * Resolves and caches the {@link CsvFormatConfig} for the given argument, honouring any
     * {@link CsvFormat} annotation carried by the argument itself.
     *
     * @param type The argument describing the value
     * @return The resolved format
     */
    public CsvFormatConfig formatConfigFor(Argument<?> type) {
        return cachedFormat(type, true);
    }

    /**
     * Resolves and caches the {@link CsvFormatConfig} of the records described by the given
     * argument, honouring any {@link CsvFormat} annotation carried by the argument itself.
     *
     * @param type The argument describing the records
     * @return The resolved format
     */
    public CsvFormatConfig recordFormatConfigFor(Argument<?> type) {
        return cachedFormat(type, false);
    }

    private CsvFormatConfig cachedFormat(Argument<?> type, boolean inline) {
        AnnotationValue<CsvFormat> format = type.getAnnotationMetadata().findAnnotation(CsvFormat.class).orElse(null);
        if (format == null) {
            return CsvIntrospection.formatFor(type.getType());
        }
        return formatConfigCache.computeIfAbsent(new FormatKey(type.getType(), format, inline),
            key -> inline ? computeFormatConfig(type) : computeRecordFormatConfig(type));
    }

    /**
     * Computes the header for an element type without caching. Used when no DI context is
     * available.
     *
     * @param elementType The declared element type
     * @param registry    The serde registry used to enumerate subtypes
     * @return The resolved header
     */
    public static CsvHeader computeHeader(Argument<?> elementType, SerdeRegistry registry) {
        Class<?> rawType = elementType.getType();
        Collection<? extends BeanIntrospection<? extends Object>> subtypes;
        try {
            @SuppressWarnings("unchecked")
            var s = (Collection<BeanIntrospection<? extends Object>>) registry.getDeserializableSubtypes(rawType);
            subtypes = s;
        } catch (Exception e) {
            subtypes = List.of();
        }
        if (subtypes.isEmpty()) {
            List<String> cols = CsvIntrospection.columnsFor(rawType);
            if (cols.isEmpty()) {
                cols = CsvIntrospection.propertyNamesFor(rawType);
            }
            return new CsvHeader(cols.isEmpty() ? List.of(rawType.getSimpleName().toLowerCase()) : cols, CsvFormat.Header.PRESENT);
        }
        List<String> union = new ArrayList<>();
        // First, collect discriminator column from parent/subtype metadata
        String discriminatorColumn = null;
        BeanIntrospection<?> parentIntrospection = null;
        try {
            parentIntrospection = BeanIntrospector.SHARED.findIntrospection(rawType).orElse(null);
            if (parentIntrospection != null) {
                SubtypeInfo info = SubtypeInfo.createForType(parentIntrospection.getAnnotationMetadata());
                if (info != null) {
                    discriminatorColumn = info.discriminatorName();
                }
            }
        } catch (Exception ignored) {
        }
        // Add discriminator column first if present
        if (discriminatorColumn != null) {
            union.add(discriminatorColumn);
        }
        for (BeanIntrospection<?> subtype : subtypes) {
            List<String> cols = CsvIntrospection.columnsFor(subtype.getBeanType());
            if (cols.isEmpty()) {
                cols = CsvIntrospection.propertyNamesFor(subtype.getBeanType());
            }
            for (String col : cols) {
                if (!union.contains(col)) {
                    union.add(col);
                }
            }
        }
        if (union.isEmpty()) {
            union.add(rawType.getSimpleName().toLowerCase());
        }
        return new CsvHeader(union, CsvFormat.Header.PRESENT);
    }

    /**
     * Computes the format config for an argument without caching. Used when no DI context is
     * available.
     *
     * @param type The argument describing the value
     * @return The resolved format
     */
    public static CsvFormatConfig computeFormatConfig(Argument<?> type) {
        if (!type.getAnnotationMetadata().hasAnnotation(CsvFormat.class)) {
            return CsvIntrospection.formatFor(type.getType());
        }
        // An annotation on a property makes the value inline, so it never has its own header row.
        return computeRecordFormatConfig(type).withHeader(CsvFormat.Header.ABSENT);
    }

    /**
     * Computes the format config of the records described by an argument without caching. Used
     * when no DI context is available.
     *
     * @param type The argument describing the records
     * @return The resolved format
     */
    public static CsvFormatConfig computeRecordFormatConfig(Argument<?> type) {
        return type.getAnnotationMetadata()
            .findAnnotation(CsvFormat.class)
            .map(format -> CsvIntrospection.applyFormat(type.getType(), format))
            .orElseGet(() -> CsvIntrospection.formatFor(type.getType()));
    }

    /**
     * Key of a format that is overridden by an annotation.
     *
     * @param type   The type of the value
     * @param format The annotation
     * @param inline Whether the value is an inline cell
     */
    private record FormatKey(Class<?> type, AnnotationValue<CsvFormat> format, boolean inline) {
    }
}
