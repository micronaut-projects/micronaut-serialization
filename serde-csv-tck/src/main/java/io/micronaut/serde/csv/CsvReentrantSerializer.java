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

import io.micronaut.context.annotation.Secondary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.Serializer.EncoderContext;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Custom serializer for {@link CsvReentrantInner} that performs a nested
 * {@link CsvObjectMapper#writeValueAsBytes} call while the outer encode (of the enclosing
 * {@link CsvReentrantWrapper}) is in progress. Without buffer reentrancy, the nested call would
 * reset the shared {@code ThreadLocal} buffer and clobber the outer serialization, producing
 * corrupted output.
 */
@Singleton
@Secondary
public final class CsvReentrantSerializer implements Serializer<CsvReentrantInner> {

    @Inject
    CsvObjectMapper mapper;

    @Override
    public void serialize(Encoder encoder, EncoderContext context,
                          Argument<? extends CsvReentrantInner> type,
                          CsvReentrantInner value) throws IOException {
        // Nested write while the outer encode is in progress. This used to clobber the shared
        // ThreadLocal buffer, corrupting the outer CSV output.
        byte[] leafBytes = mapper.writeValueAsBytes(value.leaf());
        // Strip the trailing newline so the leaf row is embedded as a clean single cell; this
        // keeps the assertion focused on buffer reentrancy rather than CSV quoting of newlines.
        encoder.encodeString(new String(leafBytes, StandardCharsets.UTF_8).strip());
    }
}
