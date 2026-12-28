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
package io.micronaut.serde.csv.encoder;

import io.micronaut.core.annotation.Internal;
import io.micronaut.serde.csv.CsvUnknownColumnPolicy;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Immutable column layout for header-driven projection. Maps incoming keys (CSV column names
 * or property names) to fixed column indices, enabling per-row projection onto the header.
 *
 * @param columns The header columns in order
 * @param keyToIndex Map from key (column name or property name) to column index
 * @param unknownColumnPolicy Policy for keys not in the header
 * @since 3.3.0
 */
@Internal
public record CsvColumnLayout(List<String> columns,
                              Map<String, Integer> keyToIndex,
                              CsvUnknownColumnPolicy unknownColumnPolicy) {

    /**
     * Creates a layout from the given header columns. Both the column names and the property
     * names (which may differ due to {@code @CsvProperty} renames) are accepted as keys.
     *
     * @param columns The header columns
     * @param propertyNames The bean property names aligned with columns (may be empty or equal to columns)
     * @param unknownColumnPolicy Policy for unknown keys
     * @return The layout
     * @since 3.3.0
     */
    public static CsvColumnLayout of(List<String> columns,
                                     List<String> propertyNames,
                                     @Nullable CsvUnknownColumnPolicy unknownColumnPolicy) {
        Map<String, Integer> keyToIndex = IntStream.range(0, columns.size())
            .boxed()
            .collect(Collectors.toMap(
                columns::get,
                i -> i,
                (a, b) -> a,
                () -> new LinkedHashMap<>(columns.size() * 2)
            ));
        if (propertyNames != null && propertyNames.size() == columns.size()) {
            for (int i = 0; i < columns.size(); i++) {
                String propName = propertyNames.get(i);
                if (!propName.equals(columns.get(i))) {
                    keyToIndex.putIfAbsent(propName, i);
                }
            }
        }
        return new CsvColumnLayout(
            List.copyOf(columns),
            Collections.unmodifiableMap(keyToIndex),
            unknownColumnPolicy == null ? CsvUnknownColumnPolicy.IGNORE : unknownColumnPolicy
        );
    }

    /**
     * Creates a layout for the records of a type that are written with other columns than the
     * type declares. The serializer of the type writes the declared column names, so each of them
     * is mapped to the column that is configured for the same property.
     *
     * @param columns             The header columns
     * @param propertyNames       The bean property names aligned with columns
     * @param typeFormat          The format the type declares
     * @param unknownColumnPolicy Policy for unknown keys
     * @return The layout
     * @since 3.3.0
     */
    public static CsvColumnLayout of(List<String> columns,
                                     List<String> propertyNames,
                                     CsvFormatConfig typeFormat,
                                     @Nullable CsvUnknownColumnPolicy unknownColumnPolicy) {
        CsvColumnLayout layout = of(columns, propertyNames, unknownColumnPolicy);
        if (typeFormat.columns().equals(columns)) {
            return layout;
        }
        Map<String, Integer> keyToIndex = new LinkedHashMap<>(layout.keyToIndex());
        for (int i = 0; i < typeFormat.columns().size(); i++) {
            String declared = typeFormat.columns().get(i);
            if (columns.contains(declared)) {
                continue;
            }
            int index = propertyNames.indexOf(typeFormat.propertyNames().get(i));
            if (index >= 0) {
                keyToIndex.put(declared, index);
            } else {
                // The name can also be the name of another property
                keyToIndex.remove(declared);
            }
        }
        return new CsvColumnLayout(layout.columns(), Collections.unmodifiableMap(keyToIndex), layout.unknownColumnPolicy());
    }

    /**
     * Returns the number of columns in the layout.
     *
     * @return The column count
     * @since 3.3.0
     */
    public int size() {
        return columns.size();
    }

    /**
     * Returns the column index for the given key, or {@code null} if the key is not in the header.
     *
     * @param key The column name or property name
     * @return The column index, or {@code null} if unknown
     * @since 3.3.0
     */
    public @Nullable Integer indexOf(String key) {
        return keyToIndex.get(key);
    }

    /**
     * Returns an unmodifiable list of the header columns.
     *
     * @return The columns
     * @since 3.3.0
     */
    @Override
    public List<String> columns() {
        return columns;
    }
}
