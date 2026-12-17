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

import io.micronaut.core.annotation.Introspected;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;

/**
 * Test fixture: mutable bean with an ignored property that has a non-null initial value.
 * Reading a row without the ignored column must leave the initialized value intact.
 */
@Introspected
@CsvFormat(columns = {"name", "id"})
public class CsvIgnoredInitializedProperty {

    private String name;
    private String id;

    @CsvProperty(ignore = true)
    private String secret = "INITIAL";

    /**
     * Creates an empty instance.
     */
    public CsvIgnoredInitializedProperty() {
    }

    /**
     * Returns the name.
     *
     * @return The name
     */
    public String getName() {
        return name;
    }

    /**
     * Sets the name.
     *
     * @param name The name
     */
    public void setName(String name) {
        this.name = name;
    }

    /**
     * Returns the id.
     *
     * @return The id
     */
    public String getId() {
        return id;
    }

    /**
     * Sets the id.
     *
     * @param id The id
     */
    public void setId(String id) {
        this.id = id;
    }

    /**
     * Returns the ignored secret.
     *
     * @return The secret
     */
    public String getSecret() {
        return secret;
    }

    /**
     * Sets the ignored secret.
     *
     * @param secret The secret
     */
    public void setSecret(String secret) {
        this.secret = secret;
    }
}