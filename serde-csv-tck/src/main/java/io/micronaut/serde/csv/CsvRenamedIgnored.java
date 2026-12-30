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

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;
import org.jspecify.annotations.Nullable;

/**
 * Test fixture: explicit columns that name ignored properties by every name they have.
 */
@Serdeable
@CsvFormat(columns = {"full_name", "secret", "secret_column", "token", "password", "id"})
public record CsvRenamedIgnored(
    String id,
    @CsvProperty(name = "full_name") String name,
    @CsvProperty(name = "secret_column", ignore = true) @Nullable String secret,
    @JsonIgnore @Nullable String token,
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @Nullable String password
) {
}
