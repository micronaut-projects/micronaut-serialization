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
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.exceptions.NullValueSerdeException;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.exceptions.path.ReferencePath;
import org.jspecify.annotations.Nullable;

import java.io.IOException;

/**
 * Exception helpers used by generated serdes.
 */
@Internal
@UsedByGeneratedCode
public final class GeneratedSerdeExceptionUtil {

    private static final String UNABLE_TO_DESERIALIZE_TYPE = "Unable to deserialize type [";
    private static final String NOT_PRESENT_OR_NULL_MESSAGE = "] is not present or is null in the supplied data";

    private GeneratedSerdeExceptionUtil() {
    }

    /**
     * Result of a generated deserializer property dispatch.
     *
     * @since 3.0
     */
    public enum PropertyDispatchResult {
        /**
         * The property was handled successfully.
         */
        HANDLED,
        /**
         * No property matched the incoming name.
         */
        UNKNOWN,
        /**
         * The property was already handled.
         */
        DUPLICATE,
        /**
         * The property rejected a null value.
         */
        NULL
    }

    /**
     * Creates a {@link SerdeException} for an unknown property and enriches it with the property path.
     *
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The property argument.
     * @return The configured exception.
     */
    public static SerdeException unknownProperty(Argument<?> beanType,
                                                 Argument<?> propertyArgument) {
        String propertyName = propertyArgument.getName();
        SerdeException serdeException = new SerdeException("Unknown property [" + propertyName + "] encountered during deserialization of type: " + beanType);
        serdeException.getPath().add(ReferencePath.ofProperty(beanType.getType(), propertyArgument));
        return serdeException;
    }

    /**
     * Creates a {@link SerdeException} for a duplicate property and enriches it with the property path.
     *
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The property argument.
     * @return The configured exception.
     */
    public static SerdeException duplicateProperty(Argument<?> beanType,
                                                   Argument<?> propertyArgument) {
        String propertyName = propertyArgument.getName();
        SerdeException serdeException = new SerdeException("Duplicate property [" + propertyName + "] encountered during deserialization of type: " + beanType);
        serdeException.getPath().add(ReferencePath.ofProperty(beanType.getType(), propertyArgument));
        return serdeException;
    }

    /**
     * Creates a {@link SerdeException} for an unknown enum value.
     *
     * @param enumType The enum argument being deserialized.
     * @param value    The incoming value that could not be resolved.
     * @return The configured exception.
     */
    public static SerdeException unknownEnumValue(Argument<?> enumType, String value) {
        Object[] constants = enumType.getType().getEnumConstants();
        String acceptedValues = constants == null ? "[]" : java.util.Arrays.toString(constants);
        return new SerdeException("Cannot deserialize value of type `" + enumType.getType().getName() + "` due to: Expected one of " + acceptedValues + " but was '" + value + "'");
    }

    /**
     * Handles an unknown enum value according to deserialization configuration.
     *
     * @param context  The decoder context.
     * @param enumType The enum argument being deserialized.
     * @param value    The incoming value that could not be resolved.
     * @param <E>      The enum type.
     * @return {@code null} when unknown enum values are configured to deserialize as null.
     * @throws SerdeException If the value should fail deserialization.
     * @since 3.0
     */
    public static <E extends Enum<E>> @Nullable E handleUnknownEnumValue(Deserializer.DecoderContext context,
                                                                         Argument<E> enumType,
                                                                         String value) throws SerdeException {
        boolean unknownAsNull = context.getFeatures().contains(DeserializationConfiguration.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL);
        if (unknownAsNull) {
            return null;
        }
        throw unknownEnumValue(enumType, value);
    }

    /**
     * Creates an exception for a null value assigned to a property that cannot accept null.
     *
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The property argument.
     * @return The configured exception.
     * @since 3.0
     */
    public static SerdeException nullValue(Argument<?> beanType,
                                           Argument<?> propertyArgument) {
        return new SerdeException(UNABLE_TO_DESERIALIZE_TYPE + beanType.getType().getName() +
            "]. Non-null property [" + propertyArgument + "] is null in the supplied data");
    }

    /**
     * Creates an exception for a null value assigned to a constructor parameter that cannot accept null,
     * with the message the runtime object deserializer produces.
     *
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The parameter argument.
     * @param index            The parameter index.
     * @return The configured exception.
     * @since 3.2
     */
    public static SerdeException nullConstructorParameter(Argument<?> beanType,
                                                          Argument<?> propertyArgument,
                                                          int index) {
        return new SerdeException(UNABLE_TO_DESERIALIZE_TYPE + beanType.getType().getName() +
            "]. Non-null constructor parameter [" + propertyArgument + "] at index [" + index + "] is null in the supplied data");
    }

    /**
     * Creates an exception for a required property that is absent or null in the input.
     *
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The property argument.
     * @return The configured exception.
     * @since 3.2
     */
    public static SerdeException requiredProperty(Argument<?> beanType,
                                                  Argument<?> propertyArgument) {
        return new SerdeException(UNABLE_TO_DESERIALIZE_TYPE + beanType.getType().getName() +
            "]. Required property [" + propertyArgument + "] is not present in supplied data");
    }

    /**
     * Creates an exception for a required property that is explicitly null in the input.
     *
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The property argument.
     * @return The configured exception.
     * @since 3.2
     */
    public static SerdeException requiredPropertyNull(Argument<?> beanType,
                                                      Argument<?> propertyArgument) {
        return new SerdeException(UNABLE_TO_DESERIALIZE_TYPE + beanType.getType().getName() +
            "]. Required property [" + propertyArgument + NOT_PRESENT_OR_NULL_MESSAGE);
    }

    /**
     * Creates an exception for a required constructor parameter that is absent or null in the input.
     *
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The parameter argument.
     * @param index            The parameter index.
     * @return The configured exception.
     * @since 3.2
     */
    public static SerdeException requiredConstructorParameter(Argument<?> beanType,
                                                              Argument<?> propertyArgument,
                                                              int index) {
        return new SerdeException(UNABLE_TO_DESERIALIZE_TYPE + beanType.getType().getName() +
            "]. Required constructor parameter [" + propertyArgument + "] at index [" + index + NOT_PRESENT_OR_NULL_MESSAGE);
    }

    /**
     * Whether every constructor parameter has to be present in the input.
     *
     * @param context The decoder context.
     * @return {@code true} if all creator parameters are required
     * @since 3.2
     */
    public static boolean requireAllCreatorParameters(Deserializer.DecoderContext context) {
        return context.getDeserializationConfiguration()
            .map(DeserializationConfiguration::isRequireAllCreatorParameters)
            .orElse(false);
    }

    /**
     * Whether primitive values should reject explicit null input.
     *
     * @param context The decoder context.
     * @return {@code true} if explicit null primitive values should fail deserialization
     * @since 3.0
     */
    public static boolean failOnNullForPrimitives(Deserializer.DecoderContext context) {
        return context.getDeserializationConfiguration()
            .map(DeserializationConfiguration::isFailOnNullForPrimitives)
            .orElse(true);
    }

    /**
     * Whether unknown properties should be skipped.
     *
     * @param context The decoder context.
     * @return {@code true} if unknown properties should be ignored
     * @since 3.0
     */
    public static boolean ignoreUnknown(Deserializer.DecoderContext context) {
        return context.getDeserializationConfiguration()
            .map(DeserializationConfiguration::isIgnoreUnknown)
            .orElse(true);
    }

    /**
     * Whether constructor arguments should reject missing or explicit null values.
     *
     * @param context The decoder context.
     * @return {@code true} if strict nullable deserialization is enabled
     * @since 3.0
     */
    public static boolean strictNullable(Deserializer.DecoderContext context) {
        return context.getDeserializationConfiguration()
            .map(DeserializationConfiguration::isStrictNullable)
            .orElse(false);
    }

    /**
     * Creates an exception for a constructor parameter rejected by strict nullable deserialization.
     *
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The property argument.
     * @return The configured exception.
     * @since 3.0
     */
    public static SerdeException strictNullableConstructorParameter(Argument<?> beanType,
                                                                    Argument<?> propertyArgument) {
        SerdeException serdeException = new SerdeException(UNABLE_TO_DESERIALIZE_TYPE + beanType.getType().getName() +
            "]. Non-null constructor parameter [" + propertyArgument + NOT_PRESENT_OR_NULL_MESSAGE);
        serdeException.getPath().add(ReferencePath.ofProperty(beanType.getType(), propertyArgument));
        return serdeException;
    }

    /**
     * Converts any {@link Throwable} into a {@link SerdeException} and appends a property path segment.
     *
     * @param exception        The original exception.
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The property argument.
     * @return A serde exception enriched with property path information.
     */
    public static SerdeException withPropertyPath(Throwable exception,
                                                  Argument<?> beanType,
                                                  Argument<?> propertyArgument) {
        return withPropertyPath(exception, beanType, propertyArgument, "Error decoding property [");
    }

    /**
     * Adds the index of a list element to the path of a serialization failure.
     *
     * @param failure The failure
     * @param values  The list
     * @param type    The type of the list
     * @param index   The index of the element
     * @return The failure
     * @since 3.3
     */
    public static SerdeException withSerializationElementPath(SerdeException failure,
                                                              Iterable<?> values,
                                                              Argument<?> type,
                                                              int index) {
        failure.getPath().add(ReferencePath.ofCollection(values.getClass(), type, index));
        return failure;
    }

    /**
     * Converts any {@link Throwable} raised while writing a property into a {@link SerdeException}
     * and appends a property path segment, with the message the runtime object serializer produces.
     *
     * @param exception        The original exception.
     * @param beanType         The declaring bean argument.
     * @param propertyArgument The property argument.
     * @return A serde exception enriched with property path information.
     * @since 3.2
     */
    public static SerdeException withSerializationPropertyPath(Throwable exception,
                                                               Argument<?> beanType,
                                                               Argument<?> propertyArgument) {
        return withPropertyPath(exception, beanType, propertyArgument, "Error getting property [");
    }

    private static SerdeException withPropertyPath(Throwable exception,
                                                   Argument<?> beanType,
                                                   Argument<?> propertyArgument,
                                                   String messagePrefix) {
        SerdeException serdeException;
        if (exception instanceof NullValueSerdeException) {
            serdeException = nullValue(beanType, propertyArgument);
        } else if (exception instanceof SerdeException existing) {
            serdeException = existing;
        } else {
            serdeException = new SerdeException(messagePrefix + propertyArgument + "] of type [" + beanType.getType() + "]: " + exception.getMessage(), exception);
        }
        serdeException.getPath().add(ReferencePath.ofProperty(beanType.getType(), propertyArgument));
        return serdeException;
    }

    /**
     * Converts a failure raised while instantiating the deserialized type into the exception the
     * runtime object deserializer produces; I/O failures pass through unchanged.
     *
     * @param exception The original exception.
     * @param beanType  The deserialized type.
     * @return The exception to throw.
     * @since 3.2
     */
    public static IOException instantiationFailure(Exception exception, Argument<?> beanType) {
        if (exception instanceof IOException ioException) {
            return ioException;
        }
        return new SerdeException("Error deserializing type: " + beanType, exception);
    }
}
