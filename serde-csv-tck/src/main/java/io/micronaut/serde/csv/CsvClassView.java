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

import com.fasterxml.jackson.annotation.JsonView;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;
import org.jspecify.annotations.Nullable;

/**
 * Test fixture: a view declared on the type, which applies to the properties that do not declare their own.
 */
@Serdeable
@CsvFormat(header = CsvFormat.Header.PRESENT)
@JsonView(CsvViewBean.CsvViews.Internal.class)
public record CsvClassView(
    @Nullable String secret,
    @JsonView(CsvViewBean.CsvViews.Public.class) String name
) {
}
