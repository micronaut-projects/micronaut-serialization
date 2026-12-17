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

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.csv.annotation.CsvProperty;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Shared column/property-name resolution for CSV bean serdes. Both
 * {@link CsvBeanSerializer} and {@link CsvBeanDeserializer} delegate here so the
 * empty-columns fallback (use bean property names) is defined once.
 */
final class CsvColumnResolution {

    private CsvColumnResolution() {
    }

    static List<String> resolveColumns(CsvFormatConfig fmt, BeanIntrospection<?> introspection) {
        List<String> columns = fmt.columns();
        if (!columns.isEmpty()) {
            // The resolved format already carries the CSV column names derived from
            // {@link CsvProperty#name()} (plus any {@link CsvProperty#order()} sorting) in
            // declaration order, so reuse them instead of raw bean property names.
            return columns;
        }
        // Fallback: no resolved columns (e.g. the DEFAULT config); use bean property names.
        List<String> resolved = new ArrayList<>(introspection.getBeanProperties().size());
        for (BeanProperty<?, ?> p : introspection.getBeanProperties()) {
            if (!isIgnored(p)) {
                resolved.add(p.getName());
            }
        }
        return resolved;
    }

    static List<String> resolvePropNames(CsvFormatConfig fmt, BeanIntrospection<?> introspection, List<String> columns) {
        // When the columns come from the resolved format, use its aligned bean property names.
        // Otherwise fall back to bean property names.
        if (!columns.isEmpty() && !fmt.columns().isEmpty()) {
            return fmt.propertyNames();
        }
        List<String> resolved = new ArrayList<>(introspection.getBeanProperties().size());
        for (BeanProperty<?, ?> p : introspection.getBeanProperties()) {
            if (!isIgnored(p)) {
                resolved.add(p.getName());
            }
        }
        return resolved;
    }

    /**
     * Resolves the columns and property names to write for the given type, excluding properties
     * that are ignored by CSV or that are not part of the current JSON view.
     *
     * @param fmt           The resolved CSV format
     * @param introspection The bean introspection
     * @param view          The current view, or {@code null} for all properties
     * @return The resolved columns and aligned property names
     * @since 3.3.0
     */
    static ResolvedColumns resolveColumns(CsvFormatConfig fmt, BeanIntrospection<?> introspection, @Nullable Class<?> view) {
        List<String> columns = resolveColumns(fmt, introspection);
        List<String> propNames = resolvePropNames(fmt, introspection, columns);
        if (view == null) {
            return new ResolvedColumns(columns, propNames);
        }
        List<String> filteredColumns = new ArrayList<>(columns.size());
        List<String> filteredPropNames = new ArrayList<>(propNames.size());
        for (int i = 0; i < columns.size(); i++) {
            String column = columns.get(i);
            String propName = i < propNames.size() ? propNames.get(i) : column;
            BeanProperty<?, ?> property = introspection.getProperty(propName).orElse(null);
            if (property == null) {
                // Not backed by a bean property (for example a constant column), keep it.
                filteredColumns.add(column);
                filteredPropNames.add(propName);
                continue;
            }
            if (isIgnored(property) || !hasView(propertyViews(property), view)) {
                continue;
            }
            filteredColumns.add(column);
            filteredPropNames.add(propName);
        }
        return new ResolvedColumns(List.copyOf(filteredColumns), List.copyOf(filteredPropNames));
    }

    /**
     * Returns the JSON views declared by a property, from both Jackson's {@code @JsonView} and
     * Micronaut's {@code @SerdeConfig(views = ...)}.
     *
     * @param property The bean property
     * @return The declared views, or an empty array when the property is view-agnostic
     * @since 3.3.0
     */
    static Class<?>[] propertyViews(BeanProperty<?, ?> property) {
        AnnotationMetadata metadata = property.getAnnotationMetadata();
        Class<?>[] jackson = metadata.classValues("com.fasterxml.jackson.annotation.JsonView");
        Class<?>[] serde = metadata.classValues(SerdeConfig.class, SerdeConfig.VIEWS);
        if (jackson.length == 0) {
            return serde;
        }
        if (serde.length == 0) {
            return jackson;
        }
        Class<?>[] merged = Arrays.copyOf(jackson, jackson.length + serde.length);
        System.arraycopy(serde, 0, merged, jackson.length, serde.length);
        return merged;
    }

    /**
     * Checks whether the given view includes any of the declared views, using the same rules as
     * the shared serde contexts ({@code candidate.isAssignableFrom(view)}).
     *
     * @param views The declared views
     * @param view  The current view, or {@code null} when no view is active
     * @return {@code true} when the property is visible for the view
     * @since 3.3.0
     */
    static boolean hasView(Class<?>[] views, @Nullable Class<?> view) {
        if (view == null || views.length == 0) {
            return true;
        }
        for (Class<?> candidate : views) {
            if (candidate.isAssignableFrom(view)) {
                return true;
            }
        }
        return false;
    }

    static boolean isIgnored(BeanProperty<?, ?> property) {
        return property.getAnnotationMetadata()
            .findAnnotation(CsvProperty.class)
            .map(csvProperty -> csvProperty.booleanValue("ignore").orElse(false))
            .orElse(false);
    }

    /**
     * The resolved columns and the bean property names aligned with them.
     *
     * @param columns       The CSV column names in order
     * @param propertyNames The bean property names aligned with {@code columns}
     * @since 3.3.0
     */
    record ResolvedColumns(List<String> columns, List<String> propertyNames) {
    }
}
