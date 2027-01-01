/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.serde.config.annotation;

import io.micronaut.context.annotation.Executable;
import io.micronaut.core.annotation.BuildTimeInit;
import io.micronaut.core.annotation.Internal;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.annotation.Repeatable;

/**
 * Meta-annotation with meta annotation members that different annotation
 * models can be bind to.
 *
 * <p>This annotation shouldn't be used directly instead a concrete annotation
 * API for JSON like JSON-B or Jackson annotations should be used.</p>
 */
@Internal
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.ANNOTATION_TYPE)
@Inherited
public @interface SerdeConfig {

    /**
     * Internal marker for a JAXB {@code @XmlID} property.
     */
    @Internal
    String XML_ID = "xmlId";

    /**
     * Internal marker set on the document-scoped identifier property ({@link SerManagedRef.Scope#DOCUMENT}) of a bean
     * whose repeated occurrences in a document are written and read as that identifier, as with Jackson
     * {@code @JsonIdentityInfo}. A JAXB {@code @XmlID} bean is always written in full and referenced only through
     * explicit {@link #ID_REFERENCE} properties.
     */
    @Internal
    String OBJECT_IDENTITY = "objectIdentity";

    /**
     * Internal marker for a property that references beans by their document-scoped identifier.
     * The value is an {@link IdReference}.
     */
    @Internal
    String ID_REFERENCE = "idReference";

    /**
     * Internal marker for a constructor parameter that declares a default value and accepts {@code null}, so that an
     * explicit {@code null} is told apart from a missing value. The introspection reports every parameter with a
     * default value as nullable.
     */
    @Internal
    String NULLABLE_WITH_DEFAULT = "nullableWithDefault";

    /**
     * The meta annotation for property.
     */
    String META_ANNOTATION_PROPERTY = "Property";

    /**
     * The meta annotation for property order.
     */
    String META_ANNOTATION_PROPERTY_ORDER = "PropertyOrder";

    /**
     * Used to store the type that will serialize this type.
     */
    String SERIALIZE_AS = "serAs";

    /**
     * Used to store the type that will deserialize this type.
     */
    String DESERIALIZE_AS = "deserAs";

    /**
     * Whether to validate at compilation time the config.
     */
    String VALIDATE = "validate";

    /**
     * The property to use.
     */
    String PROPERTY = "property";

    /**
     * Whether the XML property should be serialized as an attribute.
     */
    String XML_ATTRIBUTE_PROPERTY = "xmlAttributeProperty";

    /**
     * Whether the XML property should be serialized as unwrapped text content.
     */
    String XML_TEXT_PROPERTY = "xmlTextProperty";

    /**
     * Whether the XML property is represented as a whitespace-separated lexical list.
     */
    String XML_LIST_PROPERTY = "xmlListProperty";

    /**
     * Whether the XML property contributes mixed text and element content.
     */
    String XML_MIXED_PROPERTY = "xmlMixedProperty";

    /**
     * Whether an any-getter/any-setter map represents XML attributes.
     */
    String XML_ANY_ATTRIBUTE_PROPERTY = "xmlAnyAttributeProperty";

    /**
     * Whether an any-getter/any-setter map represents XML child elements.
     */
    String XML_ANY_ELEMENT_PROPERTY = "xmlAnyElementProperty";

    /**
     * Whether the XML property should be serialized as CDATA content.
     */
    String XML_CDATA_PROPERTY = "xmlCDataProperty";

    /**
     * The XML namespace URI bound to a property or root element.
     */
    String XML_NAMESPACE = "xmlNamespace";

    /**
     * The XML namespace URI bound to a collection wrapper element.
     */
    String XML_WRAPPER_NAMESPACE = "xmlWrapperNamespace";

    /**
     * The XML default lexical value applied when a present element is empty.
     */
    String XML_DEFAULT_VALUE = "xmlDefaultValue";

    /**
     * The XML null handling policy for an element property or collection item.
     */
    String XML_NILLABLE = "xmlNillable";

    /**
     * The XML null handling policy for a collection wrapper element.
     */
    String XML_WRAPPER_NILLABLE = "xmlWrapperNillable";

    /**
     * Whether the type carries XML-specific root element configuration.
     */
    String XML_ROOT_ELEMENT = "xmlRootElement";

    /**
     * Whether this property is required (must be present in the input).
     */
    String REQUIRED = "required";

    /**
     * Is it ignored.
     */
    String IGNORED = "ignored";

    /**
     * Is it ignored for deserialization.
     */
    String IGNORED_DESERIALIZATION = "ignoredDeserialization";

    /**
     * Is it ignored for serialization.
     */
    String IGNORED_SERIALIZATION = "ignoredSerialization";

    /**
     * Include strategy.
     */
    String INCLUDE = "include";

    /**
     * Include content strategy.
     */
    String INCLUDE_CONTENT = "includeContent";

    /**
     * Whether an existing value should be updated instead of replaced.
     */
    String MERGE = "merge";

    /**
     * Property filter name.
     */
    String FILTER = "filter";

    /**
     * Is this property to be used only for reading.
     */
    String READ_ONLY = "readOnly";

    /**
     * Is this property to be used only for writing.
     */
    String WRITE_ONLY = "writeOnly";

    /**
     * A type name mapping. Used for subtype binding.
     * The type name to be used during serialization.
     */
    String TYPE_NAME = "typeName";

    /**
     * A type name mapping used for subtype binding with multiple names.
     * All the names would be mapped to the class during deserialization.
     */
    String TYPE_NAMES = "typeNames";

    /**
     * A type name mapping. Used for subtype binding.
     */
    String TYPE_NAME_CLASS_SIMPLE_NAME_PLACEHOLDER = "$CLASS_SIMPLE_NAME";

    /**
     * The type property used for subtype binding.
     */
    String TYPE_PROPERTY = "typeProperty";

    /**
     * Type properties used for subtype binding when multiple discriminator properties apply.
     */
    String TYPE_PROPERTIES = "typeProperties";

    /**
     * Type property values used for subtype binding when multiple discriminator properties apply.
     */
    String TYPE_PROPERTY_VALUES = "typePropertyValues";

    /**
     * The type discriminator type.
     */
    String TYPE_DISCRIMINATOR_TYPE = "typeDiscriminatorType";

    /**
     * If the type property should be visible.
     */
    String TYPE_PROPERTY_VISIBLE = "typePropertyVisible";

    /**
     * A property that should be used to wrap this value when serializing.
     */
    String WRAPPER_PROPERTY = "wrapperProperty";

    /**
     * A property that should be used as a first item and the value as the second in the array wrap when serializing.
     */
    String ARRAY_WRAPPER_PROPERTY = "arrayWrapperProperty";

    /**
     * A pattern to use.
     */
    String PATTERN = "pattern";

    /**
     * The serialization shape to use.
     */
    String SHAPE = "shape";

    /**
     * The numeric base to use.
     */
    String RADIX = "radix";

    /**
     * A locale to use.
     */
    String LOCALE = "locale";

    /**
     * A time zone to use.
     */
    String TIMEZONE = "timezone";

    /**
     * if parsing is required whether to be lenient.
     */
    String LENIENT = "lenient";

    /**
     * Format features to enable.
     */
    String FEATURES_WITH = "featuresWith";

    /**
     * Format features to disable.
     */
    String FEATURES_WITHOUT = "featuresWithout";

    /**
     * Custom serializer class.
     */
    String SERIALIZER_CLASS = "serializerClass";

    /**
     * Custom deserializer class.
     */
    String DESERIALIZER_CLASS = "deserializerClass";

    /**
     * The views an element is part of.
     */
    String VIEWS = "views";

    /**
     * Aliases for deserialization.
     */
    String ALIASES = "aliases";

    /**
     * Naming strategy.
     */
    String NAMING = "naming";

    /**
     * Runtime naming strategy class.
     */
    String RUNTIME_NAMING = "runtimeNaming";

    /**
     * The naming strategy to apply when serializing properties.
     * Overrides {@link #NAMING} for serialization only.
     *
     * @see #NAMING
     * @see #DESERIALIZE_NAMING
     */
    String SERIALIZE_NAMING = "serializeNaming";

    /**
     * The naming strategy to apply when deserializing properties.
     * Overrides {@link #NAMING} for deserialization only.
     *
     * @see #NAMING
     * @see #SERIALIZE_NAMING
     */
    String DESERIALIZE_NAMING = "deserializeNaming";

    /**
     * The compile-time resolved property name used during serialization.
     * Falls back to {@link #PROPERTY} if not set.
     *
     * @see #PROPERTY
     * @see #DESERIALIZE_PROPERTY_NAME
     */
    String SERIALIZE_PROPERTY_NAME = "serializeProperty";

    /**
     * The compile-time resolved property name used during deserialization.
     * Falls back to {@link #PROPERTY} if not set.
     *
     * @see #PROPERTY
     * @see #SERIALIZE_PROPERTY_NAME
     */
    String DESERIALIZE_PROPERTY_NAME = "deserializeProperty";

    /**
     * Runtime naming strategy class used during serialization,
     * when the strategy cannot be resolved at compile time.
     * Falls back to {@link #RUNTIME_NAMING} if not set.
     *
     * @see #RUNTIME_NAMING
     * @see #DESERIALIZE_RUNTIME_NAMING
     */
    String SERIALIZE_RUNTIME_NAMING = "serializeRuntimeNaming";

    /**
     * Runtime naming strategy class used during deserialization,
     * when the strategy cannot be resolved at compile time.
     * Falls back to {@link #RUNTIME_NAMING} if not set.
     *
     * @see #RUNTIME_NAMING
     * @see #SERIALIZE_RUNTIME_NAMING
     */
    String DESERIALIZE_RUNTIME_NAMING = "deserializeRuntimeNaming";

    String SOURCEGEN_SHAPE = "sourcegenShape";

    String SOURCEGEN_SERIALIZER_ELIGIBLE = "sourcegenSerializerEligible";

    String SOURCEGEN_DESERIALIZER_ELIGIBLE = "sourcegenDeserializerEligible";

    String SOURCEGEN_SERIALIZER_FALLBACK_REASONS = "sourcegenSerializerFallbackReasons";

    String SOURCEGEN_DESERIALIZER_FALLBACK_REASONS = "sourcegenDeserializerFallbackReasons";

    String SOURCEGEN_SERIALIZER_CLASS = "sourcegenSerializerClass";

    String SOURCEGEN_DESERIALIZER_CLASS = "sourcegenDeserializerClass";

    /**
     * Internal metadata type for wrapped settings.
     */
    @Internal
    @interface SerUnwrapped {
        String NAME = SerUnwrapped.class.getName();
        String PREFIX = "prefix";
        String SUFFIX = "suffix";
    }

    /**
     * Internal metadata for a JSON getter.
     */
    @Internal
    @Executable
    @interface SerGetter {
    }

    /**
     * Ignore handling meta annotation.
     */
    @Internal
    @interface SerIgnored {

        /**
         * Is it unknown ignored.
         */
        String IGNORE_UNKNOWN = "ignoreUnknown";

        /**
         * Is deserialization of ignored properties allowed.
         */
        String ALLOW_DESERIALIZE = "allowDeserialize";

        /**
         * Is serialization of ignored properties allowed.
         */
        String ALLOW_SERIALIZE = "allowSerialize";

        /**
         * Ignore handling meta annotation on type.
         */
        @interface SerType { }
    }

    /**
     * Include property meta annotation.
     */
    @interface SerIncluded {
    }

    /**
     * Internal metadata for a JSON any getter.
     */
    @Internal
    @Executable
    @interface SerAnyGetter {
    }

    /**
     * Internal metadata for a setter.
     */
    @Internal
    @Executable
    @interface SerSetter {
    }

    /**
     * Internal metadata for any setter.
     */
    @Internal
    @Executable
    @SerdeConfig
    @interface SerAnySetter {
    }

    /**
     * Used to store errors.
     */
    @Internal
    @interface SerError {
    }

    /**
     * Managed reference.
     */
    @Internal
    @interface SerManagedRef {

        /**
         * The managed property alias.
         */
        String ALIAS = "alias";

        /**
         * The managed-reference scope.
         */
        String SCOPE = "scope";

        /**
         * @return The managed-reference scope
         */
        @SuppressWarnings("java:S1845") // The constant holds the annotation member name for metadata lookups.
        Scope scope() default Scope.PROPERTY;

        /**
         * Managed-reference scopes.
         */
        enum Scope {
            /** Reference is available while decoding the managed property. */
            PROPERTY,
            /** Reference is available for the enclosing document. */
            DOCUMENT
        }

    }

    /**
     * Back reference.
     */
    @Internal
    @interface SerBackRef {

        /**
         * The managed property alias.
         */
        String ALIAS = "alias";
    }

    /**
     * Meta annotations for subtyped mapping.
     */
    @Internal
    @interface SerSubtyped {

        /**
         * @return the subtypes
         */
        SerSubtype[] value() default {};

        /**
         * Is default implementation.
         */
        String DEFAULT_IMPL = "defaultImpl";

        /**
         * Is discriminator visible.
         */
        String DISCRIMINATOR_VISIBLE = "discriminatorVisible";

        /**
         * The discriminator to use.
         */
        String DISCRIMINATOR_TYPE = "dt";

        /**
         * The discriminator value to use.
         */
        String DISCRIMINATOR_VALUE = "dv";

        /**
         * The discriminator property to use.
         */
        String DISCRIMINATOR_PROP = "dp";

        /**
         * Whether the subtype metadata came from JSON-B type information.
         */
        String JSONB_TYPE_INFO = "jsonbTypeInfo";

        /**
         * The discriminator type.
         */
        enum DiscriminatorType {
            PROPERTY, WRAPPER_OBJECT, WRAPPER_ARRAY, EXISTING_PROPERTY, EXTERNAL_PROPERTY
        }

        /**
         * The discriminator value kind.
         */
        @BuildTimeInit("io.micronaut.serde.config.annotation.SerdeConfig$SerSubtyped$DiscriminatorValueKind")
        enum DiscriminatorValueKind {
            CLASS_NAME, CLASS_SIMPLE_NAME, NAME, MINIMAL_CLASS, DEDUCTION
        }

        /**
         * Meta annotation for a mapped subtype.
         */
        @Repeatable(SerSubtyped.class)
        @interface SerSubtype {
        }
    }

    /**
     * Meta-annotation used to model the value used during serialization.
     */
    @Internal
    @interface SerValue {
    }

    /**
     * Meta-annotation used to model the value used during map key serialization.
     */
    @Internal
    @interface SerKey {
    }

    /**
     * Meta-annotation used to model the property that provides the type id during serialization.
     */
    @Internal
    @interface SerTypeId {
    }

    /**
     * Meta-annotation used to model the enum constant to use for unknown values.
     *
     * @since 3.0
     */
    @Internal
    @interface SerEnumDefaultValue {
    }

    /**
     * How a property references beans by their document-scoped identifier.
     */
    @Internal
    enum IdReference {
        /**
         * The value, or each element of a collection value, is always written and read as the identifier
         * (JAXB {@code @XmlIDREF}, Jackson {@code @JsonIdentityReference(alwaysAsId = true)}).
         */
        ALWAYS_ID,
        /**
         * The value is written in full on its first occurrence in the document and as the identifier afterwards;
         * when read, a scalar value is an identifier reference that may precede the referenced object.
         */
        OBJECT_OR_ID
    }

    /**
     * Include strategies for serialization.
     */
    enum SerInclude {

        /**
         * Value that indicates that property is to be always included,
         * independent of value of the property.
         */
        ALWAYS,

        /**
         * Value that indicates that only properties with non-null
         * values are to be included.
         */
        NON_NULL,

        /**
         * Value that indicates that properties are included unless their value
         * is:
         *<ul>
         *  <li>null</li>
         *  <li>"absent" value of a referential type (like Java 8 `Optional`, or
         *     {link java.util.concurrent.atomic.AtomicReference}); that is, something
         *     that would not deference to a non-null value.
         * </ul>
         */
        NON_ABSENT,

        /**
         * Value that indicates that only properties with null value,
         * or what is considered empty, are not to be included.
         */
        NON_EMPTY,

        /**
         * Value that indicates that properties are included unless their value is the default value
         * of the property type as defined by its Java implementation.
         * All values considered "empty" (as per NON_EMPTY) are also excluded.
         */
        NON_DEFAULT,

        /**
         * Pseudo-value used to indicate that the higher-level defaults make sense, to avoid overriding inclusion value.
         * For example, if returned for a property, this would use defaults for the class that contains property,
         * if any defined; and if none is defined for that, then global serialization inclusion details.
         */
        USE_DEFAULTS,

        /**
         * Ignore the property.
         */
        NEVER
    }

    /**
     * Creator mode used when invoking the {@link io.micronaut.core.annotation.Creator}.
     */
    enum SerCreatorMode {
        /**
         * Use a single argument as the value.
         */
        DELEGATING,
        /**
         * From properties.
         */
        PROPERTIES
    }
}
