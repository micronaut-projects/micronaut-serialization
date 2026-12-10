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
package io.micronaut.serde.oracle.jdbc.json;

import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Experimental;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import oracle.jdbc.OracleConnection;
import oracle.jdbc.spi.JsonProvider;

import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Configures Oracle JDBC connections to use the binary JSON mapper of this application context.
 *
 * @since 3.3.0
 */
@Singleton
@Experimental
@Requires(classes = JsonProvider.class)
public final class OracleJdbcJsonProviderConfiguration {
    // Oracle's service loader creates the provider. Only string parameters cross the JDBC boundary.
    private static final Map<String, OracleJdbcJsonBinaryObjectMapper> MAPPERS = new ConcurrentHashMap<>();
    private final String mapperId = UUID.randomUUID().toString();

    OracleJdbcJsonProviderConfiguration(OracleJdbcJsonBinaryObjectMapper mapper) {
        MAPPERS.put(mapperId, mapper);
    }

    /**
     * Select this context's mapper for physical connections opened with the given properties.
     *
     * @param properties The JDBC connection properties
     * @since 3.3.0
     */
    public void configure(Properties properties) {
        properties.setProperty(OracleConnection.CONNECTION_PROPERTY_PROVIDER_JSON, MicronautJsonProvider.NAME);
        properties.setProperty(OracleConnection.CONNECTION_PROPERTY_PROVIDER_JSON + ".mapper", mapperId);
    }

    static OracleJdbcJsonBinaryObjectMapper lookup(String mapperId) {
        var mapper = MAPPERS.get(mapperId);
        if (mapper == null) {
            throw new IllegalArgumentException("The Oracle JSON mapper is unknown or its application context has closed");
        }
        return mapper;
    }

    @PreDestroy
    void unregister() {
        MAPPERS.remove(mapperId);
    }
}
