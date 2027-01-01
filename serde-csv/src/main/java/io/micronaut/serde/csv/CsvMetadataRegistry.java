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
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import io.micronaut.serde.support.util.SubtypeInfo;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Micronaut DI-managed registry for CSV metadata caches.
 *
 * <p>Holds the headers, which depend on the {@link SerdeRegistry}, so their lifetime is bound to
 * the application context instead of the JVM.</p>
 *
 * @since 3.3.0
 */
@Singleton
@BootstrapContextCompatible
@Internal
public class CsvMetadataRegistry {

    private static final AtomicReference<@Nullable CsvMetadataRegistry> CURRENT = new AtomicReference<>();

    // Cache keyed by registry identity + element type to prevent cross-registry header reuse.
    // WeakHashMap keys allow SerdeRegistry instances to be garbage collected when their context
    // is destroyed, preventing memory leaks.
    private final Map<SerdeRegistry, ConcurrentHashMap<Argument<?>, CsvHeader>> headerCacheByRegistry =
        Collections.synchronizedMap(new WeakHashMap<>());

    public CsvMetadataRegistry() {
        CURRENT.set(this);
    }

    /**
     * Returns the current DI-managed registry instance, or {@code null} when no application
     * context has initialised this bean yet.
     *
     * @return the current registry instance, or {@code null} if not yet initialised
     */
    public static @Nullable CsvMetadataRegistry instance() {
        return CURRENT.get();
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
            List<String> cols = columnsOrPropertyNames(rawType);
            return new CsvHeader(cols.isEmpty() ? List.of(rawType.getSimpleName().toLowerCase()) : cols, CsvFormat.Header.PRESENT);
        }
        Set<String> union = new LinkedHashSet<>();
        // First, collect discriminator column from parent/subtype metadata
        String discriminatorColumn = discriminatorColumn(rawType);
        // Add discriminator column first if present
        if (discriminatorColumn != null) {
            union.add(discriminatorColumn);
        }
        for (BeanIntrospection<?> subtype : subtypes) {
            union.addAll(columnsOrPropertyNames(subtype.getBeanType()));
        }
        if (union.isEmpty()) {
            union.add(rawType.getSimpleName().toLowerCase());
        }
        return new CsvHeader(List.copyOf(union), CsvFormat.Header.PRESENT);
    }

    private static @Nullable String discriminatorColumn(Class<?> rawType) {
        try {
            BeanIntrospection<?> introspection = BeanIntrospector.SHARED.findIntrospection(rawType).orElse(null);
            if (introspection != null) {
                SubtypeInfo info = SubtypeInfo.createForType(introspection.getAnnotationMetadata());
                return info == null ? null : info.discriminatorName();
            }
        } catch (Exception ignored) {
            // The header is then resolved without a discriminator
        }
        return null;
    }

    private static List<String> columnsOrPropertyNames(Class<?> type) {
        List<String> columns = CsvIntrospection.columnsFor(type);
        return columns.isEmpty() ? CsvIntrospection.propertyNamesFor(type) : columns;
    }
}
