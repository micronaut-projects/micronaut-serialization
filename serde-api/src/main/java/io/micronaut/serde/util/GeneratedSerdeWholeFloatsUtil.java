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
import io.micronaut.core.annotation.UsedByGeneratedCode;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.exceptions.SerdeException;

import java.io.IOException;
import java.util.Set;

/**
 * {@link SerializationConfiguration.Feature#WRITE_WHOLE_FLOATS_AS_INTEGERS} for the built-in and the generated
 * serializers. A serializer asks {@link #enabled(Serializer.EncoderContext)} once, when it is created, and writes
 * with {@link #encodeDouble(Encoder, double)} where the answer is true.
 *
 * @since 3.3.0
 */
@Internal
@UsedByGeneratedCode
public final class GeneratedSerdeWholeFloatsUtil {

    /**
     * Every whole number of this magnitude or less is a {@code double}. It is {@code Number.MAX_SAFE_INTEGER + 1}
     * of JavaScript.
     */
    private static final long MAX_WHOLE = 1L << 53;

    private static final Set<SerializationConfiguration.Feature> FEATURE =
        Set.of(SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS);

    private static final Argument<Double> BOXED_DOUBLE = Argument.of(Double.class);
    private static final Argument<Float> BOXED_FLOAT = Argument.of(Float.class);

    private GeneratedSerdeWholeFloatsUtil() {
    }

    /**
     * @param context The encoder context
     * @return Whether whole floating-point values are written as integers
     */
    public static boolean enabled(Serializer.EncoderContext context) {
        return context.getFeatures().contains(SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS);
    }

    /**
     * Whether the serializers the context resolves for the floating-point types a generated serializer writes
     * itself are the built-in ones, see {@link BuiltInFloatingPointSerializer}. A generated serializer decides this
     * once, when it is specialized, and leaves the bean to the runtime serializer otherwise, which writes each
     * property with the serializer the application registered. Only the types asked for are resolved: a bean
     * that writes no {@code float} is not affected by how a serializer of {@code float} is registered.
     *
     * @param context The encoder context
     * @param doubles Whether to resolve the serializer of {@code double}
     * @param floats  Whether to resolve the serializer of {@code float}
     * @return Whether the serializers resolved are built in
     * @throws SerdeException If a serializer cannot be resolved
     */
    public static boolean hasBuiltInSerializers(Serializer.EncoderContext context, boolean doubles, boolean floats) throws SerdeException {
        if (doubles && !(isBuiltIn(context, Argument.DOUBLE) && isBuiltIn(context, BOXED_DOUBLE))) {
            return false;
        }
        return !floats || isBuiltIn(context, Argument.FLOAT) && isBuiltIn(context, BOXED_FLOAT);
    }

    private static boolean isBuiltIn(Serializer.EncoderContext context, Argument<?> type) throws SerdeException {
        return context.findSerializer(type) instanceof BuiltInFloatingPointSerializer;
    }

    /**
     * The context of a bean that enables the feature, for the serializers of its properties.
     *
     * @param context The encoder context
     * @return The context with the feature
     */
    public static Serializer.EncoderContext withFeature(Serializer.EncoderContext context) {
        return context.withFeatures(FEATURE, Set.of());
    }

    /**
     * The context of a bean that disables the feature, for the serializers of its properties.
     *
     * @param context The encoder context
     * @return The context without the feature
     */
    public static Serializer.EncoderContext withoutFeature(Serializer.EncoderContext context) {
        return context.withFeatures(Set.of(), FEATURE);
    }

    /**
     * Writes a whole value of magnitude at most 2<sup>53</sup> as an integer and any other value as it is.
     * The comparison is false for {@code NaN}, an infinity and a fraction; negative zero is written as {@code 0}.
     * A format whose encoding follows the declared type of a field keeps the value as it is, see
     * {@link Encoder#allowsWholeFloatsAsIntegers()}.
     *
     * @param encoder The encoder
     * @param value   The value
     * @throws IOException If an I/O error occurs
     */
    public static void encodeDouble(Encoder encoder, double value) throws IOException {
        long whole = (long) value;
        if (whole == value && whole >= -MAX_WHOLE && whole <= MAX_WHOLE && encoder.allowsWholeFloatsAsIntegers()) {
            encoder.encodeLong(whole);
        } else {
            encoder.encodeDouble(value);
        }
    }

    /**
     * Writes a whole value of magnitude at most 2<sup>53</sup> as an integer and any other value as it is.
     *
     * @param encoder The encoder
     * @param value   The value
     * @throws IOException If an I/O error occurs
     */
    public static void encodeFloat(Encoder encoder, float value) throws IOException {
        long whole = (long) value;
        if (whole == value && whole >= -MAX_WHOLE && whole <= MAX_WHOLE && encoder.allowsWholeFloatsAsIntegers()) {
            encoder.encodeLong(whole);
        } else {
            encoder.encodeFloat(value);
        }
    }
}
