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
package io.micronaut.serde.csv.introspection;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.csv.CsvMetadataRegistry;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Resolves the CSV format and column layout for a bean type from the compile-time generated
 * {@link BeanIntrospection} metadata.
 *
 * <p>This is the runtime seam shared by the CSV backends: the Apache Commons CSV and Jackson
 * CSV mappers both consume the resulting {@link CsvFormatConfig}. Resolution never uses
 * reflection, so it is compatible with GraalVM native images, and the result is cached per
 * type so the serialization hot path only performs a cache lookup.</p>
 * @since 3.2.5
 */
@Internal
public final class CsvIntrospection {

    private static final ClassValue<CsvFormatConfig> CACHE = new ClassValue<>() {
        @Override
        protected CsvFormatConfig computeValue(Class<?> type) {
            return resolve(type);
        }
    };

    private CsvIntrospection() {
    }

    /**
     * Resolves and caches the CSV format for the given type. Types without an introspection
     * or without CSV annotations resolve to {@link CsvFormatConfig#DEFAULT}.
     *
     * <p>The cache is a {@link ClassValue} so that entries are released together with the
     * class they describe instead of pinning application classes for the lifetime of the
     * JVM.</p>
     *
     * @param type The bean type
     * @return The resolved format
     */
    public static CsvFormatConfig formatFor(Class<?> type) {
        return CACHE.get(type);
    }

    /**
     * Resolves the CSV format that applies to a value described by the given argument. A
     * {@link CsvFormat} annotation carried by the argument (for example on the annotated
     * bean property) overrides the format of the argument's own type. The returned format is
     * the format of a single, self-contained CSV value, so it never has its own header row.
     *
     * @param type The argument describing the value
     * @return The resolved format
     */
    public static CsvFormatConfig formatFor(Argument<?> type) {
        CsvMetadataRegistry meta = CsvMetadataRegistry.instance();
        if (meta != null) {
            return meta.formatConfigFor(type);
        }
        return CsvMetadataRegistry.computeFormatConfig(type);
    }

    /**
     * Resolves the ordered column names for the given type.
     *
     * @param type The bean type
     * @return The ordered column names, or an empty list when unknown
     */
    public static List<String> columnsFor(Class<?> type) {
        return formatFor(type).columns();
    }

    /**
     * Resolves the bean property names aligned with {@link #columnsFor(Class)}.
     *
     * @param type The bean type
     * @return The ordered property names, or an empty list when unknown
     */
    public static List<String> propertyNamesFor(Class<?> type) {
        return formatFor(type).propertyNames();
    }

    private static CsvFormatConfig resolve(Class<?> type) {
        BeanIntrospection<?> introspection = findIntrospection(type);
        if (introspection == null) {
            return CsvFormatConfig.DEFAULT;
        }
        AnnotationMetadata metadata = introspection.getAnnotationMetadata();
        AnnotationValue<CsvFormat> format = metadata.findAnnotation(CsvFormat.class).orElse(null);
        String[] configuredColumns = format == null ? new String[0] : format.stringValues("columns");
        ResolvedColumns resolved = resolveColumns(introspection, metadata, configuredColumns);
        boolean explicitColumns = configuredColumns.length > 0;
        CsvFormatConfig csvFormatConfig = CsvFormatConfig.DEFAULT
            .withColumns(explicitColumns, resolved.columns(), resolved.propertyNames());
        if (format == null) {
            return csvFormatConfig;
        }
        return CsvFormatConfig.of(format, csvFormatConfig);
    }

    private static ResolvedColumns resolveColumns(BeanIntrospection<?> introspection,
                                                  AnnotationMetadata metadata,
                                                  String[] configuredColumns) {
        if (configuredColumns.length > 0) {
            Set<String> ignored = new HashSet<>();
            for (BeanProperty<?, ?> property : introspection.getBeanProperties()) {
                AnnotationValue<CsvProperty> csvProperty = property.getAnnotationMetadata()
                    .findAnnotation(CsvProperty.class)
                    .orElse(null);
                if (csvProperty != null && csvProperty.booleanValue("ignore").orElse(false)) {
                    ignored.add(property.getName());
                }
            }
            List<String> columns = new ArrayList<>();
            for (String column : configuredColumns) {
                if (!ignored.contains(column)) {
                    columns.add(column);
                }
            }
            return new ResolvedColumns(columns, columns);
        }
        List<Column> columns = new ArrayList<>();
        int index = 0;
        boolean hasExplicitOrder = false;
        for (BeanProperty<?, ?> property : introspection.getBeanProperties()) {
            AnnotationValue<CsvProperty> csvProperty = property.getAnnotationMetadata()
                .findAnnotation(CsvProperty.class)
                .orElse(null);
            if (csvProperty != null && csvProperty.booleanValue("ignore").orElse(false)) {
                index++;
                continue;
            }
            String originalName = property.getName();
            String name = property.getAnnotationMetadata()
                .stringValue(SerdeConfig.class, SerdeConfig.PROPERTY)
                .filter(value1 -> !value1.isEmpty())
                .orElse(originalName);
            int order = -1;
            if (csvProperty != null) {
                name = csvProperty.stringValue("name").filter(value -> !value.isEmpty()).orElse(name);
                order = csvProperty.intValue("order").orElse(-1);
                if (order >= 0) {
                    hasExplicitOrder = true;
                }
            }
            columns.add(new Column(name, originalName, originalName, order, index++));
        }
        String[] unifiedOrder = metadata.stringValues(SerdeConfig.META_ANNOTATION_PROPERTY_ORDER);
        if (unifiedOrder.length > 0) {
            sortByPropertyOrder(columns, unifiedOrder);
        } else if (hasExplicitOrder) {
            // Sort by @CsvProperty(order) even without @CsvFormat
            sort(columns);
        }
        // else: keep declaration order (no sorting)
        List<String> names = new ArrayList<>(columns.size());
        List<String> propertyNames = new ArrayList<>(columns.size());
        for (Column column : columns) {
            names.add(column.name());
            propertyNames.add(column.propertyName());
        }
        return new ResolvedColumns(List.copyOf(names), List.copyOf(propertyNames));
    }

    private static void sortByPropertyOrder(List<Column> columns, String[] order) {
        Set<String> serializedNames = new HashSet<>(columns.size());
        for (Column column : columns) {
            serializedNames.add(column.propertyName());
        }
        columns.sort(Comparator
            .comparingInt((Column column) -> propertyOrderIndex(order, column, serializedNames))
            .thenComparingInt(Column::index));
    }

    private static int propertyOrderIndex(String[] order, Column column, Set<String> serializedNames) {
        for (int i = 0; i < order.length; i++) {
            String entry = order[i];
            if (column.propertyName().equals(entry)
                || (column.originalName().equals(entry) && !serializedNames.contains(entry))) {
                return i;
            }
        }
        return Integer.MAX_VALUE;
    }

    private static void sort(List<Column> columns) {
        // Caller ensures at least one column has explicit order
        columns.sort(Comparator
            .comparingInt((Column column) -> column.order() < 0 ? Integer.MAX_VALUE : column.order())
            .thenComparingInt(Column::index));
    }

    private static @Nullable BeanIntrospection<?> findIntrospection(Class<?> type) {
        return BeanIntrospector.SHARED.findIntrospection(type).orElse(null);
    }

    private record Column(String name, String propertyName, String originalName, int order, int index) {
    }

    private record ResolvedColumns(List<String> columns, List<String> propertyNames) {
    }
}
