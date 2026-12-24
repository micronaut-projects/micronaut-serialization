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

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.Nullable;

/**
 * Options controlling list read/write behavior. Currently only the unknown-column policy
 * is configurable; additional options may be added without breaking existing call sites.
 *
 * @param unknownColumns What to do with a value key or file column not named in the {@link CsvHeader}.
 * @since 3.3.0
 */
@Internal
public record CsvListOptions(@Nullable CsvUnknownColumnPolicy unknownColumns) {

    /**
     * The default options: {@link CsvUnknownColumnPolicy#IGNORE}.
     */
    public static final CsvListOptions DEFAULT = new CsvListOptions(CsvUnknownColumnPolicy.IGNORE);

    public CsvListOptions {
        unknownColumns = unknownColumns == null ? CsvUnknownColumnPolicy.IGNORE : unknownColumns;
    }

    /**
     * Creates options with the given unknown-column policy.
     *
     * @param unknownColumns The unknown-column policy
     * @return The options
     * @since 3.3.0
     */
    public static CsvListOptions of(@Nullable CsvUnknownColumnPolicy unknownColumns) {
        return unknownColumns == null ? DEFAULT : new CsvListOptions(unknownColumns);
    }
}
