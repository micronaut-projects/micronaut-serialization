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

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.UsedByGeneratedCode;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.FormatConfiguration;
import io.micronaut.serde.FormattedDeserializer;
import io.micronaut.serde.FormattedSerializer;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.util.EnumSet;
import java.util.Set;

/**
 * Fallback helpers used by generated serdes when a runtime object serde is required.
 *
 * @since 3.0
 */
@Internal
@UsedByGeneratedCode
public final class GeneratedSerdeFallbackUtil {

    // We should consider writing them in the actual generated code; For now we don't implement extra features
    private static final Set<SerializationConfiguration.Feature> SUPPORTED_SER_FEATURES = SerializationConfiguration.DEFAULT_FEATURES;
    // The generated serializers that call withWholeFloatsRuntimeObjectFallback write this feature themselves
    private static final Set<SerializationConfiguration.Feature> SUPPORTED_SER_FEATURES_WITH_WHOLE_FLOATS = withWholeFloats(SUPPORTED_SER_FEATURES);
    private static final Set<DeserializationConfiguration.Feature> SUPPORTED_DESER_FEATURES = DeserializationConfiguration.DEFAULT_FEATURES;

    private GeneratedSerdeFallbackUtil() {
    }

    /**
     * Returns the generated deserializer unless the active features require the runtime object deserializer.
     *
     * @param generatedDeserializer The generated deserializer
     * @param context               The decoder context
     * @param type                  The target type
     * @return The generated deserializer or a runtime object deserializer
     * @throws SerdeException If no deserializer can be resolved
     * @since 3.0
     */
    @SuppressWarnings({"unchecked", "rawtypes", "java:S1452"})
    public static Deserializer<?> withRuntimeObjectFallback(Deserializer<?> generatedDeserializer,
                                                            Deserializer.DecoderContext context,
                                                            Argument<?> type) throws SerdeException {
        if (supportsFeatures(context)
            && !hasRuntimeNamingStrategy(context.getSerdeConfiguration().orElse(null))
            && !isCustomised(type)) {
            return generatedDeserializer;
        }
        Deserializer<?> objectDeserializer = context.findDeserializer(Argument.OBJECT_ARGUMENT);
        return objectDeserializer.createSpecific(context, (Argument) type);
    }

    /**
     * Returns the generated serializer unless the active features require the runtime object serializer.
     *
     * @param generatedSerializer The generated serializer
     * @param context             The encoder context
     * @param type                The target type
     * @return The generated serializer or a runtime object serializer
     * @throws SerdeException If no serializer can be resolved
     * @since 3.0
     */
    @SuppressWarnings({"unchecked", "rawtypes", "java:S1452"})
    public static Serializer<?> withRuntimeObjectFallback(Serializer<?> generatedSerializer,
                                                          Serializer.EncoderContext context,
                                                          Argument<?> type) throws SerdeException {
        if (supportsFeatures(context)
            && !hasRuntimeNamingStrategy(context.getSerdeConfiguration().orElse(null))
            && !sortsPropertiesAlphabetically(context.getSerializationConfiguration().orElse(null))
            && !isCustomised(type)) {
            return generatedSerializer;
        }
        Serializer<?> objectSerializer = context.findSerializer(Argument.OBJECT_ARGUMENT);
        return objectSerializer.createSpecific(context, (Argument) type);
    }

    /**
     * Returns the generated serializer unless the active features require the runtime object serializer, for a
     * generated serializer that writes {@link SerializationConfiguration.Feature#WRITE_WHOLE_FLOATS_AS_INTEGERS}
     * itself. A serializer generated before the feature calls
     * {@link #withRuntimeObjectFallback(Serializer, Serializer.EncoderContext, Argument)} and steps aside for it.
     *
     * <p>Where the feature is on in the context or the bean sets it, the runtime serializer wrote the bean before
     * the generated serializers knew the feature, each property with the serializer the registry selects. There
     * the generated serializer also steps aside when the application registered a serializer of its own for a
     * scalar type that the generated serializer writes itself.</p>
     *
     * @param generatedSerializer The generated serializer
     * @param context             The encoder context
     * @param type                The target type
     * @param setsFeature         Whether the bean sets the feature, on or off
     * @param scalars             The scalar types of the properties the generated serializer writes itself, as
     *                            {@link GeneratedSerdeWholeFloatsUtil#hasBuiltInSerializers(Serializer.EncoderContext, int)}
     *                            takes them
     * @param <T>                 The type the generated serializer writes
     * @return The generated serializer or a runtime object serializer
     * @throws SerdeException If no serializer can be resolved
     * @since 3.3.0
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static <T> Serializer<T> withWholeFloatsRuntimeObjectFallback(Serializer<T> generatedSerializer,
                                                                         Serializer.EncoderContext context,
                                                                         Argument<?> type,
                                                                         boolean setsFeature,
                                                                         int scalars) throws SerdeException {
        Set<SerializationConfiguration.Feature> features = context.getFeatures();
        boolean wholeFloats = SUPPORTED_SER_FEATURES_WITH_WHOLE_FLOATS.equals(features);
        if ((wholeFloats || SUPPORTED_SER_FEATURES.equals(features))
            && !hasRuntimeNamingStrategy(context.getSerdeConfiguration().orElse(null))
            && !sortsPropertiesAlphabetically(context.getSerializationConfiguration().orElse(null))
            && !isCustomised(type)
            && (!(setsFeature || wholeFloats) || GeneratedSerdeWholeFloatsUtil.hasBuiltInSerializers(context, scalars))) {
            return generatedSerializer;
        }
        Serializer<?> objectSerializer = context.findSerializer(Argument.OBJECT_ARGUMENT);
        return objectSerializer.createSpecific(context, (Argument) type);
    }

    /**
     * Returns the generated enum serializer unless feature override metadata requires the runtime enum serializer.
     *
     * @param generatedSerializer The generated enum serializer
     * @param context             The encoder context
     * @param type                The target type
     * @return The generated serializer or a runtime enum serializer
     * @throws SerdeException If no serializer can be resolved
     * @since 3.0
     */
    @SuppressWarnings({"unchecked", "rawtypes", "java:S1452"})
    public static Serializer<?> withRuntimeEnumFallback(Serializer<?> generatedSerializer,
                                                        Serializer.EncoderContext context,
                                                        Argument<?> type) throws SerdeException {
        if (supportsFeatures(context)) {
            return generatedSerializer;
        }
        Serializer<?> enumSerializer = context.findSerializer(Enum.class);
        return enumSerializer.createSpecific(context, (Argument) type);
    }

    /**
     * Returns the generated enum deserializer unless feature override metadata requires the runtime enum deserializer.
     *
     * @param generatedDeserializer The generated enum deserializer
     * @param context               The decoder context
     * @param type                  The target type
     * @return The generated deserializer or a runtime enum deserializer
     * @throws SerdeException If no deserializer can be resolved
     * @since 3.0
     */
    @SuppressWarnings("java:S1452")
    public static Deserializer<?> withRuntimeEnumFallback(Deserializer<?> generatedDeserializer,
                                                          Deserializer.DecoderContext context,
                                                          Argument<?> type) throws SerdeException {
        if (supportsFeatures(context)) {
            return generatedDeserializer;
        }
        Deserializer<?> enumDeserializer = context.findDeserializer(Enum.class);
        return enumDeserializer.createSpecific(context, (Argument) type);
    }

    /**
     * Returns a runtime formatted serializer for generated enum serializers.
     *
     * @param context The encoder context
     * @param type    The target type
     * @param format  The format configuration
     * @return A runtime formatted enum serializer
     * @throws SerdeException If no serializer can be resolved
     * @since 3.0
     */
    @SuppressWarnings({"unchecked", "rawtypes", "java:S1452"})
    public static Serializer<?> runtimeFormattedEnumSerializer(Serializer.EncoderContext context,
                                                               Argument<?> type,
                                                               FormatConfiguration format) throws SerdeException {
        // Always get the fallback if FormattedSerializer#createSpecific is invoked
        Serializer<?> enumSerializer = context.findSerializer(Enum.class);
        if (enumSerializer instanceof FormattedSerializer formattedSerializer) {
            return formattedSerializer.createSpecific(context, type, format);
        }
        return enumSerializer.createSpecific(context, (Argument) type);
    }

    /**
     * Returns a runtime formatted deserializer for generated enum deserializers.
     *
     * @param context The decoder context
     * @param type    The target type
     * @param format  The format configuration
     * @return A runtime formatted enum deserializer
     * @throws SerdeException If no deserializer can be resolved
     * @since 3.0
     */
    @SuppressWarnings({"unchecked", "rawtypes", "java:S1452"})
    public static Deserializer<?> runtimeFormattedEnumDeserializer(Deserializer.DecoderContext context,
                                                                   Argument<?> type,
                                                                   FormatConfiguration format) throws SerdeException {
        // Always get the fallback if FormattedSerializer#createSpecific is invoked
        Deserializer<?> enumDeserializer = context.findDeserializer(Enum.class);
        if (enumDeserializer instanceof FormattedDeserializer formattedDeserializer) {
            return formattedDeserializer.createSpecific(context, type, format);
        }
        return enumDeserializer.createSpecific(context, (Argument) type);
    }

    private static Set<SerializationConfiguration.Feature> withWholeFloats(Set<SerializationConfiguration.Feature> features) {
        EnumSet<SerializationConfiguration.Feature> withWholeFloats = EnumSet.copyOf(features);
        withWholeFloats.add(SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS);
        return Set.copyOf(withWholeFloats);
    }

    private static boolean supportsFeatures(Serializer.EncoderContext context) {
        return SUPPORTED_SER_FEATURES.equals(context.getFeatures());
    }

    /**
     * Generated object serdes write the property names resolved at build time. A property naming
     * strategy configured at runtime renames every property, so the runtime object serde owns that case.
     */
    private static boolean hasRuntimeNamingStrategy(@Nullable SerdeConfiguration configuration) {
        return configuration != null && configuration.getPropertyNamingStrategy() != null;
    }

    /**
     * Generated object serializers write properties in the order resolved at build time.
     */
    private static boolean sortsPropertiesAlphabetically(@Nullable SerializationConfiguration configuration) {
        return configuration != null && configuration.sortPropertiesAlphabetically();
    }

    private static boolean supportsFeatures(Deserializer.DecoderContext context) {
        return SUPPORTED_DESER_FEATURES.equals(context.getFeatures());
    }

    private static boolean isCustomised(Argument<?> type) {
        AnnotationMetadata annotationMetadata = type.getAnnotationMetadata();
        return annotationMetadata.hasAnnotation(SerdeConfig.SerUnwrapped.class)
            || annotationMetadata.hasAnnotation(SerdeConfig.SerIncluded.class)
            || annotationMetadata.hasAnnotation(SerdeConfig.SerIgnored.class)
            || annotationMetadata.hasAnnotation(SerdeConfig.SerSubtyped.class)
            || annotationMetadata.hasAnnotation(SerdeConfig.META_ANNOTATION_PROPERTY_ORDER)
            || hasIncludeConfig(annotationMetadata)
            || hasFormatConfig(annotationMetadata)
            || hasDiscriminatorConfig(annotationMetadata);
    }

    /**
     * A discriminator declared on the argument, such as a BSON property that uses one, is written by the
     * runtime object serializer.
     */
    private static boolean hasDiscriminatorConfig(AnnotationMetadata annotationMetadata) {
        return annotationMetadata.stringValue(SerdeConfig.class, SerdeConfig.TYPE_PROPERTY).isPresent()
            || annotationMetadata.stringValue(SerdeConfig.class, SerdeConfig.TYPE_NAME).isPresent();
    }

    private static boolean hasIncludeConfig(AnnotationMetadata annotationMetadata) {
        return annotationMetadata.enumValue(SerdeConfig.class, SerdeConfig.INCLUDE, SerdeConfig.SerInclude.class).isPresent()
            || annotationMetadata.enumValue(SerdeConfig.class, SerdeConfig.INCLUDE_CONTENT, SerdeConfig.SerInclude.class).isPresent();
    }

    private static boolean hasFormatConfig(AnnotationMetadata annotationMetadata) {
        return annotationMetadata.stringValue(SerdeConfig.class, SerdeConfig.PATTERN).isPresent()
            || annotationMetadata.stringValue(SerdeConfig.class, SerdeConfig.SHAPE).isPresent()
            || annotationMetadata.stringValue(SerdeConfig.class, SerdeConfig.LOCALE).isPresent()
            || annotationMetadata.stringValue(SerdeConfig.class, SerdeConfig.TIMEZONE).isPresent()
            || annotationMetadata.intValue(SerdeConfig.class, SerdeConfig.RADIX).isPresent()
            || annotationMetadata.booleanValue(SerdeConfig.class, SerdeConfig.LENIENT).isPresent()
            || annotationMetadata.stringValues(SerdeConfig.class, SerdeConfig.FEATURES_WITH).length > 0
            || annotationMetadata.stringValues(SerdeConfig.class, SerdeConfig.FEATURES_WITHOUT).length > 0;
    }

}
