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
package io.micronaut.serde.util;

import io.micronaut.core.annotation.Internal;

/**
 * Marks the serializers of the scalar types that Micronaut Serialization registers itself, which write the value
 * with the method of the encoder for its type: the primitive types and their wrappers, {@code String},
 * {@code BigInteger} and {@code BigDecimal}. A generated serializer writes such a property itself. Where it takes
 * over a bean that the runtime serializer wrote before, see
 * {@link GeneratedSerdeWholeFloatsUtil#hasBuiltInSerializers(io.micronaut.serde.Serializer.EncoderContext, int)},
 * it does so only when the serializers the registry selects are these, so that a serializer of a scalar type
 * that the application registered still writes every value.
 *
 * @since 3.3.0
 */
@Internal
public interface BuiltInScalarSerializer {
}
