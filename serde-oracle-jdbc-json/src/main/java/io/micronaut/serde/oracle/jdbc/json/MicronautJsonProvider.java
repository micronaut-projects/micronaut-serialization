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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.ObjectMapper;
import oracle.jdbc.spi.JsonProvider;
import oracle.jdbc.spi.OsonConverter;
import oracle.sql.json.OracleJsonGenerator;
import oracle.sql.json.OracleJsonParser;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Oracle JDBC service provider for Micronaut Serialization.
 */
@Internal
public final class MicronautJsonProvider implements JsonProvider {
    static final String NAME = "micronaut-serde";

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public List<Parameter> getParameters() {
        return List.of(MapperParameter.MAPPER);
    }

    @Override
    public OsonConverter getOsonConverter(Map<Parameter, CharSequence> parameters) {
        CharSequence mapperId = parameters.get(MapperParameter.MAPPER);
        OracleJdbcJsonBinaryObjectMapper mapper = mapperId == null
            ? ObjectMapper.getDefault(OracleJdbcJsonBinaryObjectMapper.class)
            : OracleJdbcJsonProviderConfiguration.lookup(mapperId.toString());
        return new Converter(mapper);
    }

    private enum MapperParameter implements Parameter {
        MAPPER;

        @Override
        public boolean isSensitive() {
            return false;
        }
    }

    private record Converter(OracleJdbcJsonBinaryObjectMapper mapper) implements OsonConverter {
        @Override
        public void serialize(OracleJsonGenerator generator, @Nullable Object value) {
            try {
                mapper.writeValue(generator, value, value == null ? Argument.OBJECT_ARGUMENT : Argument.ofInstance(value));
            } catch (IOException | RuntimeException e) {
                throw new IllegalStateException("Failed to write Oracle JSON", e);
            }
        }

        @Override
        public @Nullable Object deserialize(@Nullable OracleJsonParser parser, Class<?> type) {
            if (parser == null) {
                return null;
            }
            try {
                return mapper.readValue(parser, Argument.of(type));
            } catch (IOException | RuntimeException e) {
                throw new IllegalStateException("Failed to read Oracle JSON as " + type.getName(), e);
            }
        }
    }
}
