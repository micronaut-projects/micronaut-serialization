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
 * How a generated serializer writes the properties of an object: over how many methods, and the key of each.
 *
 * @since 3.3
 */
@Internal
public enum SerdeSourceGenPropertiesLayout {

    /**
     * A single object. One method writes it, as Graal takes longer for one over several. HotSpot does not JIT-compile a
     * method of more than 8000 bytes of bytecode, and a generated property write takes about 70 bytes, so the
     * properties of a wide type are written by helper methods, and every method stays compilable.
     */
    OBJECT("serializeProperties", 64, 32),

    /**
     * An element of a list, in the generated loop. What the encoder does for a property is inlined into the method that
     * writes it, and HotSpot's C2 stops inlining into a method at a size that about six properties reach. From there on
     * each property costs several calls, so few properties are written by each method. The loop itself writes none, as
     * C2 then takes up to 25% longer for a type of three properties. A key is written by its name, which is a constant
     * of the generated code, unless the encoder has to be given the key set.
     */
    LIST_ELEMENT("serializeElementProperties", 0, 3);

    private static final ClassTypeDef KEYS_AWARE_ENCODER_TYPE = ClassTypeDef.of(KeysAwareEncoder.class);
    private static final Method OF_METHOD = ReflectionUtils.getRequiredMethod(KeysAwareEncoder.class, "of", Encoder.class);
    private static final Method WHERE_REQUIRED_METHOD = ReflectionUtils.getRequiredMethod(KeysAwareEncoder.class, "whereRequired", Encoder.class);
    private static final Method ENCODE_KEY_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeKey", String.class);
    private static final Method ENCODE_KEY_KEYS_METHOD = ReflectionUtils.getRequiredMethod(KeysAwareEncoder.class, "encodeKey", Keys.class, int.class);

    private final String methodPrefix;
    private final int maxInOneMethod;
    private final int propertiesPerMethod;

    SerdeSourceGenPropertiesLayout(String methodPrefix, int maxInOneMethod, int propertiesPerMethod) {
        this.methodPrefix = methodPrefix;
        this.maxInOneMethod = maxInOneMethod;
        this.propertiesPerMethod = propertiesPerMethod;
    }

    /**
     * @param size The number of properties
     * @return Whether helper methods write them
     */
    public boolean usesHelperMethods(int size) {
        return size > maxInOneMethod;
    }

    /**
     * @return The number of properties that a helper method writes
     */
    public int propertiesPerMethod() {
        return propertiesPerMethod;
    }

    /**
     * @param from The index of the first property that a method writes
     * @param size The number of properties
     * @return The index after the last property that it writes
     */
    public int endOfMethod(int from, int size) {
        return usesHelperMethods(size) ? Math.min(size, from + propertiesPerMethod) : size;
    }

    /**
     * @param from The index of the first property that it writes
     * @return The name of a helper method
     */
    public String helperMethodName(int from) {
        return methodPrefix + from;
    }

    /**
     * @param encoder The encoder of an object
     * @return The encoder of its keys, which is null where they are written by name
     */
    public ExpressionDef keysAwareEncoder(VariableDef encoder) {
        return KEYS_AWARE_ENCODER_TYPE.invokeStatic(this == OBJECT ? OF_METHOD : WHERE_REQUIRED_METHOD, encoder);
    }

    /**
     * Writes a key.
     *
     * @param encoder          The encoder of the object
     * @param keysAwareEncoder What {@link #keysAwareEncoder(VariableDef)} gave for it
     * @param keys             The key set
     * @param name             The constant that holds the name of the key
     * @param index            The index of the key in the key set
     * @return The statement
     */
    public StatementDef encodeKey(VariableDef encoder, VariableDef keysAwareEncoder, ExpressionDef keys, ExpressionDef name, int index) {
        StatementDef fromKeySet = keysAwareEncoder.invoke(ENCODE_KEY_KEYS_METHOD, keys, ExpressionDef.constant(index));
        if (this == OBJECT) {
            return fromKeySet;
        }
        return keysAwareEncoder.isNull().ifTrue(
            StatementDef.multi(encoder.invoke(ENCODE_KEY_METHOD, name)),
            StatementDef.multi(fromKeySet)
        );
    }
}
