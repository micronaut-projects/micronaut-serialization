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
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.EnumBeanIntrospection;
import io.micronaut.core.beans.exceptions.IntrospectionException;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.config.annotation.SerdeConfig;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Enum helpers used by generated serdes.
 */
@Internal
@UsedByGeneratedCode
public final class GeneratedSerdeEnumUtil {

    /**
     * The lookups, kept on the enum class itself: a map keyed by class would keep every enum, and its
     * classloader, reachable for the life of the process, which pins a retired generation in development mode.
     */
    private static final ClassValue<EnumLookup<?>> ENUM_LOOKUPS = new ClassValue<>() {
        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        protected EnumLookup<?> computeValue(Class<?> type) {
            return buildEnumLookup((Class) type);
        }
    };

    private GeneratedSerdeEnumUtil() {
    }

    /**
     * Whether the string deserializer of a generated enum deserializer is the built-in one, see
     * {@link BuiltInStringDeserializer}. The generated deserializer decides this once, when it is created, and matches
     * the constant names directly only then, so that any other string deserializer still sees every value.
     *
     * @param stringDeserializer The string deserializer
     * @return Whether it is built in
     */
    public static boolean isBuiltInStringDeserializer(Deserializer<?> stringDeserializer) {
        return stringDeserializer instanceof BuiltInStringDeserializer;
    }

    /**
     * Resolves an enum constant from serialized input.
     *
     * @param enumType        The enum type.
     * @param serializedValue The serialized value.
     * @param context         The decoder context.
     * @param <E>             The enum type.
     * @return The matching enum constant.
     */
    @SuppressWarnings("java:S1172")
    public static <E extends Enum<E>> E enumValueOf(Class<E> enumType, String serializedValue, Deserializer.DecoderContext context) {
        E resolved = enumLookup(enumType).resolve(serializedValue);
        if (resolved != null) {
            return resolved;
        }
        return Enum.valueOf(enumType, serializedValue);
    }

    /**
     * Forgets the lookup of an enum, so that the next value resolved builds it again from the enum's current
     * metadata. Development mode calls it when a reload redefines the enum, or its introspection, in place: the
     * class stays the same, so the lookup kept on it would still hold the serialized names it had before. Nothing
     * on the resolution path checks for it.
     *
     * @param enumType The enum type
     */
    @Internal
    public static void invalidate(Class<?> enumType) {
        ENUM_LOOKUPS.remove(enumType);
    }

    @SuppressWarnings("unchecked")
    private static <E extends Enum<E>> EnumLookup<E> enumLookup(Class<E> enumType) {
        return (EnumLookup<E>) ENUM_LOOKUPS.get(enumType);
    }

    private static <E extends Enum<E>> EnumLookup<E> buildEnumLookup(Class<E> enumType) {
        Map<E, String> serializedNames = new HashMap<>();
        Map<String, E> bySerialized = new HashMap<>();
        Map<String, E> bySerializedLowerCase = new HashMap<>();
        try {
            BeanIntrospection<E> introspection = BeanIntrospection.getIntrospection(enumType);
            if (introspection instanceof EnumBeanIntrospection<E> enumBeanIntrospection) {
                for (EnumBeanIntrospection.EnumConstant<E> enumConstant : enumBeanIntrospection.getConstants()) {
                    E enumValue = enumConstant.getValue();
                    String serializedName = enumConstant.stringValue(SerdeConfig.class, SerdeConfig.PROPERTY).orElse(enumValue.name());
                    serializedNames.put(enumValue, serializedName);
                    bySerialized.putIfAbsent(serializedName, enumValue);
                    bySerializedLowerCase.putIfAbsent(serializedName.toLowerCase(Locale.ROOT), enumValue);
                }
                return new EnumLookup<>(Map.copyOf(serializedNames), Map.copyOf(bySerialized), Map.copyOf(bySerializedLowerCase));
            }
        } catch (IntrospectionException ignore) {
        }
        E[] enumConstants = enumType.getEnumConstants();
        if (enumConstants != null) {
            for (E enumConstant : enumConstants) {
                String name = enumConstant.name();
                serializedNames.put(enumConstant, name);
                bySerialized.putIfAbsent(name, enumConstant);
                bySerializedLowerCase.putIfAbsent(name.toLowerCase(Locale.ROOT), enumConstant);
            }
        }
        return new EnumLookup<>(Map.copyOf(serializedNames), Map.copyOf(bySerialized), Map.copyOf(bySerializedLowerCase));
    }

    private record EnumLookup<E extends Enum<E>>(Map<E, String> serializedNames,
                                                 Map<String, E> bySerialized,
                                                 Map<String, E> bySerializedLowerCase) {

        private @Nullable E resolve(String serializedValue) {
            return bySerialized.get(serializedValue);
        }
    }
}
