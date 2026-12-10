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

import io.micronaut.context.exceptions.BeanContextException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.UsedByGeneratedCode;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.SerializerLocator;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.exceptions.SerdeException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Set;
import java.util.function.Predicate;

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
     * The scalar types a generated serializer writes itself, one bit each, for
     * {@link #hasBuiltInSerializers(Serializer.EncoderContext, int)}. A bit stands for the primitive type and its
     * wrapper.
     */
    public static final int BOOLEAN = 1;
    public static final int BYTE = 1 << 1;
    public static final int SHORT = 1 << 2;
    public static final int CHAR = 1 << 3;
    public static final int INT = 1 << 4;
    public static final int LONG = 1 << 5;
    public static final int FLOAT = 1 << 6;
    public static final int DOUBLE = 1 << 7;
    public static final int STRING = 1 << 8;
    public static final int BIG_INTEGER = 1 << 9;
    public static final int BIG_DECIMAL = 1 << 10;

    /**
     * Every scalar type, for a generated serializer that does not say which ones it writes itself.
     */
    public static final int EVERY_SCALAR = (BIG_DECIMAL << 1) - 1;

    /**
     * Every whole number of this magnitude or less is a {@code double}. It is {@code Number.MAX_SAFE_INTEGER + 1}
     * of JavaScript.
     */
    private static final long MAX_WHOLE = 1L << 53;

    private static final Set<SerializationConfiguration.Feature> FEATURE =
        Set.of(SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS);

    // Indexed by the bit of the scalar type
    private static final Argument<?>[][] SCALAR_TYPES = {
        {Argument.BOOLEAN, Argument.of(Boolean.class)},
        {Argument.BYTE, Argument.of(Byte.class)},
        {Argument.SHORT, Argument.of(Short.class)},
        {Argument.CHAR, Argument.of(Character.class)},
        {Argument.INT, Argument.of(Integer.class)},
        {Argument.LONG, Argument.of(Long.class)},
        {Argument.FLOAT, Argument.of(Float.class)},
        {Argument.DOUBLE, Argument.of(Double.class)},
        {Argument.STRING},
        {Argument.of(BigInteger.class)},
        {Argument.of(BigDecimal.class)}
    };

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
     * Whether the serializers the context resolves for the scalar types a generated serializer writes itself are
     * the built-in ones, see {@link BuiltInScalarSerializer}. A generated serializer decides this once, when it is
     * specialized, and leaves the bean to the runtime serializer otherwise, which writes each property with the
     * serializer the application registered. Only the types asked for are resolved: a bean that writes no
     * {@code float} is not affected by how a serializer of {@code float} is registered.
     *
     * <p>A context of a registry, see {@link BuiltInScalarSerializerLookup}, answers from the serializers the
     * registry selects and creates none of them, and looks nothing up after the first time.</p>
     *
     * @param context The encoder context
     * @param scalars The scalar types to resolve the serializers of, the sum of {@link #BOOLEAN}, {@link #BYTE},
     *                {@link #SHORT}, {@link #CHAR}, {@link #INT}, {@link #LONG}, {@link #FLOAT}, {@link #DOUBLE},
     *                {@link #STRING}, {@link #BIG_INTEGER} and {@link #BIG_DECIMAL}
     * @return Whether the serializers resolved are built in
     */
    public static boolean hasBuiltInSerializers(Serializer.EncoderContext context, int scalars) {
        if (context instanceof BuiltInScalarSerializerLookup lookup) {
            return lookup.hasBuiltInScalarSerializers(scalars);
        }
        return builtInSerializers(context, scalars) == scalars;
    }

    /**
     * Resolves the serializers of scalar types by finding them, which creates a serializer of the application
     * that is selected for one of the types. A type whose serializer cannot be resolved, because the application
     * registered several and none comes first, or cannot be created, counts as one with a serializer of the
     * application: the runtime serializer, which then writes the bean, reports the failure for a bean with a
     * property of that type, and writes a bean without one.
     *
     * @param locator The encoder context
     * @param scalars The scalar types to resolve the serializers of, as
     *                {@link #hasBuiltInSerializers(Serializer.EncoderContext, int)} takes them
     * @return The scalar types among them whose serializers are built in
     */
    public static int builtInSerializers(SerializerLocator locator, int scalars) {
        return builtInSerializers(scalars, type -> {
            try {
                return locator.findSerializer(type) instanceof BuiltInScalarSerializer;
            } catch (SerdeException | BeanContextException _) {
                return false;
            }
        });
    }

    /**
     * Resolves the serializers of scalar types with a test of one type, for a registry that can tell which
     * serializer it selects for a type without creating it.
     *
     * @param scalars The scalar types to resolve the serializers of, as
     *                {@link #hasBuiltInSerializers(Serializer.EncoderContext, int)} takes them
     * @param builtIn Whether the serializer selected for a type is built in. It is asked for the primitive type
     *                and for its wrapper
     * @return The scalar types among them whose serializers are built in
     */
    public static int builtInSerializers(int scalars, Predicate<Argument<?>> builtIn) {
        int result = 0;
        for (int i = 0; i < SCALAR_TYPES.length; i++) {
            int scalar = 1 << i;
            if ((scalars & scalar) != 0 && isBuiltIn(SCALAR_TYPES[i], builtIn)) {
                result |= scalar;
            }
        }
        return result;
    }

    private static boolean isBuiltIn(Argument<?>[] types, Predicate<Argument<?>> builtIn) {
        for (Argument<?> type : types) {
            if (!builtIn.test(type)) {
                return false;
            }
        }
        return true;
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
