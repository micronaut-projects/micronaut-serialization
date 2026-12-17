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
import io.micronaut.core.annotation.Introspected;
import io.micronaut.serde.csv.annotation.CsvFormat;

/**
 * Test fixture: CSV-annotated bean with a view-sensitive property. The explicit columns make
 * the CSV serializer write a header, so view filtering is observable in both the header and rows.
 * It is {@link Introspected} rather than {@code @Serdeable} so the runtime CSV bean serializer
 * (which honors views) is used instead of a generated specialized serde.
 */
@Introspected
@CsvFormat(columns = {"name", "secret"})
public record CsvViewSerdeBean(String name, @JsonView(CsvViewBean.CsvViews.Internal.class) String secret) {
}