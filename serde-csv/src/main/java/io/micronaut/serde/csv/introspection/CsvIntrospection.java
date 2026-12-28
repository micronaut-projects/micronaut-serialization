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
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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

    /**
     * The formats of arguments that override the format of their type. They are cached with the
     * type, like the formats of the types, so equal arguments always resolve to the same instance.
     * The equality of an argument does not cover its annotations, so the annotation is the key.
     */
    private static final ClassValue<Map<ArgumentFormat, CsvFormatConfig>> ARGUMENT_CACHE = new ClassValue<>() {
        @Override
        protected Map<ArgumentFormat, CsvFormatConfig> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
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
        return argumentFormat(type, true);
    }

    /**
     * Resolves the CSV format of the records described by the given argument, for example the
     * element type of a list. A {@link CsvFormat} annotation carried by the argument overrides
     * the format of its type. Unlike {@link #formatFor(Argument)} the header mode is retained,
     * because the values are records of a document instead of inline cells.
     *
     * @param type The argument describing the records
     * @return The resolved format
     * @since 3.3.0
     */
    public static CsvFormatConfig recordFormatFor(Argument<?> type) {
        return argumentFormat(type, false);
    }

    private static CsvFormatConfig argumentFormat(Argument<?> argument, boolean inline) {
        Class<?> type = argument.getType();
        AnnotationValue<CsvFormat> annotation = argument.getAnnotationMetadata().findAnnotation(CsvFormat.class).orElse(null);
        if (annotation == null) {
            return formatFor(type);
        }
        return ARGUMENT_CACHE.get(type).computeIfAbsent(new ArgumentFormat(annotation, inline), key -> {
            CsvFormatConfig format = applyFormat(type, annotation);
            // An inline value never has its own header row
            return inline ? format.withHeader(CsvFormat.Header.ABSENT) : format;
        });
    }

    /**
     * Applies a {@link CsvFormat} annotation to the format of a type. Configured columns are
     * matched to the properties of the type, and columns of ignored properties are dropped.
     *
     * @param type   The type of the values
     * @param format The annotation to apply
     * @return The resolved format
     * @since 3.3.0
     */
    public static CsvFormatConfig applyFormat(Class<?> type, AnnotationValue<CsvFormat> format) {
        CsvFormatConfig base = formatFor(type);
        String[] configuredColumns = format.stringValues("columns");
        if (configuredColumns.length > 0) {
            ResolvedColumns resolved = resolveConfiguredColumns(findIntrospection(type), configuredColumns);
            base = base.withColumns(true, resolved.columns(), resolved.propertyNames());
        }
        return CsvFormatConfig.of(format, base);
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
        boolean explicitColumns = configuredColumns.length > 0;
        ResolvedColumns resolved = explicitColumns
            ? resolveConfiguredColumns(introspection, configuredColumns)
            : resolveColumns(introspection, metadata);
        CsvFormatConfig csvFormatConfig = CsvFormatConfig.DEFAULT
            .withColumns(explicitColumns, resolved.columns(), resolved.propertyNames());
        if (format == null) {
            return csvFormatConfig;
        }
        return CsvFormatConfig.of(format, csvFormatConfig);
    }

    /**
     * Matches explicitly configured columns to the properties of a bean. A column names a property
     * by its CSV name or by its bean property name. Columns of ignored properties are dropped, and
     * a column without a property is kept as is, since the values can be maps.
     */
    private static ResolvedColumns resolveConfiguredColumns(@Nullable BeanIntrospection<?> introspection,
                                                            String[] configuredColumns) {
        if (introspection == null) {
            List<String> columns = List.of(configuredColumns);
            return new ResolvedColumns(columns, columns);
        }
        Map<String, String> propertyByName = new HashMap<>();
        Map<String, String> propertyByColumn = new HashMap<>();
        Set<String> ignored = new HashSet<>();
        for (BeanProperty<?, ?> property : introspection.getBeanProperties()) {
            String propertyName = property.getName();
            String columnName = columnName(property);
            if (isIgnored(property)) {
                ignored.add(propertyName);
                ignored.add(serializedName(property));
                ignored.add(columnName);
            } else {
                propertyByName.put(propertyName, propertyName);
                propertyByColumn.put(columnName, propertyName);
            }
        }
        List<String> columns = new ArrayList<>(configuredColumns.length);
        List<String> propertyNames = new ArrayList<>(configuredColumns.length);
        for (String column : configuredColumns) {
            String propertyName = propertyByColumn.get(column);
            if (propertyName == null) {
                propertyName = propertyByName.get(column);
            }
            if (propertyName == null) {
                if (ignored.contains(column)) {
                    continue;
                }
                propertyName = column;
            }
            columns.add(column);
            propertyNames.add(propertyName);
        }
        return new ResolvedColumns(List.copyOf(columns), List.copyOf(propertyNames));
    }

    /**
     * Checks whether a property is excluded from CSV, either by {@link CsvProperty} or by the
     * annotations that exclude it from every serialization format.
     *
     * @param property The bean property
     * @return Whether the property has no CSV column
     * @since 3.3.0
     */
    public static boolean isIgnored(BeanProperty<?, ?> property) {
        AnnotationMetadata metadata = property.getAnnotationMetadata();
        return metadata.booleanValue(CsvProperty.class, "ignore").orElse(false)
            || metadata.booleanValue(SerdeConfig.class, SerdeConfig.IGNORED).orElse(false);
    }

    private static String serializedName(BeanProperty<?, ?> property) {
        return property.getAnnotationMetadata()
            .stringValue(SerdeConfig.class, SerdeConfig.PROPERTY)
            .filter(value -> !value.isEmpty())
            .orElse(property.getName());
    }

    private static String columnName(BeanProperty<?, ?> property) {
        return property.getAnnotationMetadata()
            .stringValue(CsvProperty.class, "name")
            .filter(value -> !value.isEmpty())
            .orElseGet(() -> serializedName(property));
    }

    private static ResolvedColumns resolveColumns(BeanIntrospection<?> introspection,
                                                  AnnotationMetadata metadata) {
        List<Column> columns = new ArrayList<>();
        int index = 0;
        boolean hasExplicitOrder = false;
        for (BeanProperty<?, ?> property : introspection.getBeanProperties()) {
            if (isIgnored(property)) {
                index++;
                continue;
            }
            String originalName = property.getName();
            String name = columnName(property);
            int order = property.getAnnotationMetadata().intValue(CsvProperty.class, "order").orElse(-1);
            if (order >= 0) {
                hasExplicitOrder = true;
            }
            columns.add(new Column(name, originalName, serializedName(property), order, index++));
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
            serializedNames.add(column.serializedName());
        }
        columns.sort(Comparator
            .comparingInt((Column column) -> propertyOrderIndex(order, column, serializedNames))
            .thenComparingInt(Column::index));
    }

    private static int propertyOrderIndex(String[] order, Column column, Set<String> serializedNames) {
        for (int i = 0; i < order.length; i++) {
            String entry = order[i];
            if (column.serializedName().equals(entry)
                || (column.propertyName().equals(entry) && !serializedNames.contains(entry))) {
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

    private record Column(String name, String propertyName, String serializedName, int order, int index) {
    }

    /**
     * Identifies the format of an argument of a type.
     *
     * @param annotation The annotation of the argument
     * @param inline     Whether the value is an inline cell
     */
    private record ArgumentFormat(AnnotationValue<CsvFormat> annotation, boolean inline) {
    }

    private record ResolvedColumns(List<String> columns, List<String> propertyNames) {
    }
}
