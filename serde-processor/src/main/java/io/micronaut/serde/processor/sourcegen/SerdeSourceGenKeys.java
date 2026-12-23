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
package io.micronaut.serde.processor.sourcegen;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.reflect.ReflectionUtils;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareEncoder;
import io.micronaut.sourcegen.model.ClassTypeDef;
import io.micronaut.sourcegen.model.ExpressionDef;
import io.micronaut.sourcegen.model.StatementDef;
import io.micronaut.sourcegen.model.VariableDef;

import java.lang.reflect.Method;

/**
 * How generated serializers write the keys of an object.
 *
 * @since 3.3
 */
@Internal
public final class SerdeSourceGenKeys {

    /**
     * The most properties one generated method writes. What the encoder does for a property is inlined into the method
     * that writes it, and HotSpot's C2 stops inlining into a method at a size that about six properties reach. From
     * there on each property costs several calls, so a wider type is written by several methods.
     */
    public static final int PROPERTIES_PER_METHOD = 3;

    private static final ClassTypeDef KEYS_AWARE_ENCODER_TYPE = ClassTypeDef.of(KeysAwareEncoder.class);
    private static final Method WHERE_REQUIRED_METHOD = ReflectionUtils.getRequiredMethod(KeysAwareEncoder.class, "whereRequired", Encoder.class);
    private static final Method ENCODE_KEY_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeKey", String.class);
    private static final Method ENCODE_KEY_KEYS_METHOD = ReflectionUtils.getRequiredMethod(KeysAwareEncoder.class, "encodeKey", Keys.class, int.class);

    private SerdeSourceGenKeys() {
    }

    /**
     * @param encoder The encoder of an object
     * @return The same encoder where it has to be given the key set, or null where it is given names
     */
    public static ExpressionDef keysAwareEncoder(VariableDef encoder) {
        return KEYS_AWARE_ENCODER_TYPE.invokeStatic(WHERE_REQUIRED_METHOD, encoder);
    }

    /**
     * Writes a key by its name, which is a constant of the generated code, unless the encoder has to be given the key set.
     *
     * @param encoder          The encoder of the object
     * @param keysAwareEncoder What {@link #keysAwareEncoder(VariableDef)} gave for it
     * @param keys             The key set
     * @param name             The constant that holds the name of the key
     * @param index            The index of the key in the key set
     * @return The statement
     */
    public static StatementDef encodeKey(VariableDef encoder, VariableDef keysAwareEncoder, ExpressionDef keys, ExpressionDef name, int index) {
        return keysAwareEncoder.isNull().ifTrue(
            StatementDef.multi(encoder.invoke(ENCODE_KEY_METHOD, name)),
            StatementDef.multi(keysAwareEncoder.invoke(ENCODE_KEY_KEYS_METHOD, keys, ExpressionDef.constant(index)))
        );
    }
}
