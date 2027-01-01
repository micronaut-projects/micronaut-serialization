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

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.csv.encoder.CsvEncoder;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import io.micronaut.serde.support.util.SerdeAnnotationUtil;
import io.micronaut.serde.util.SerdePropertyAccess;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * CSV-aware {@link Serializer} for bean types. Drives {@link CsvEncoder} from
 * {@link CsvIntrospection#formatFor(Class)} so column order, renames and ignores are honored.
 * Bean-valued properties are handled by the encoder: this serializer only resolves the property
 * serializer and delegates to it.
 *
 * <p>Instances hold only type-level metadata, so one instance is cached per type and shared
 * between documents and threads. Property serializers are resolved from the encoder context of
 * each document instead of being held here.</p>
 */
public final class CsvBeanSerializer implements Serializer<Object> {

    private final Class<?> type;
    private final @Nullable BeanIntrospection<?> introspection;
    private final List<String> columns;
    private final List<@Nullable ColumnProperty> properties;
    private final Function<Class<?>, CsvBeanSerializer> beanSerializerFactory;
    /**
     * The property serializers of the document this instance is bound to, resolved when a property
     * is first written, or {@code null} if this is the instance shared between documents.
     */
    private final @Nullable PropertySerializer @Nullable [] propertySerializers;

    public CsvBeanSerializer(Class<?> type) {
        this(type, CsvBeanSerializer::new);
    }

    CsvBeanSerializer(Class<?> type, Function<Class<?>, CsvBeanSerializer> beanSerializerFactory) {
        this.type = type;
        this.beanSerializerFactory = beanSerializerFactory;
        this.propertySerializers = null;
        BeanIntrospection<?> bi = BeanIntrospector.SHARED.findIntrospection(type).orElse(null);
        this.introspection = bi;
        CsvFormatConfig f = CsvIntrospection.formatFor(type);
        if (bi == null) {
            this.columns = List.of();
            this.properties = List.of();
        } else {
            List<String> cols = CsvColumnResolution.resolveColumns(f, bi);
            List<String> propNames = CsvColumnResolution.resolvePropNames(f, bi, cols);
            this.columns = cols;
            this.properties = resolveProperties(bi, cols, propNames);
        }
    }

    private CsvBeanSerializer(CsvBeanSerializer shared) {
        this.type = shared.type;
        this.introspection = shared.introspection;
        this.columns = shared.columns;
        this.properties = shared.properties;
        this.beanSerializerFactory = shared.beanSerializerFactory;
        this.propertySerializers = new PropertySerializer[shared.columns.size()];
    }

    /**
     * Returns a serializer for the records of one document. It resolves each property serializer
     * once instead of once per record, so it must only be used with the context of the document.
     *
     * @return The serializer for one document
     */
    CsvBeanSerializer forDocument() {
        return new CsvBeanSerializer(this);
    }

    @Override
    public Serializer<Object> createSpecific(Serializer.EncoderContext context, Argument<? extends Object> type) {
        return forDocument();
    }

    @Override
    public void serialize(Encoder encoder, Serializer.EncoderContext context, Argument<? extends Object> type, Object value) throws IOException {
        serialize(encoder, context, type, value, null, null);
    }

    /**
     * Serializes a record together with the discriminator that identifies its type.
     *
     * @param encoder            The encoder
     * @param context            The encoder context
     * @param type               The type
     * @param value              The bean
     * @param discriminator      The discriminator column, or {@code null} to write none
     * @param discriminatorValue The discriminator value
     * @throws IOException If the record cannot be encoded
     */
    void serialize(Encoder encoder,
                   Serializer.EncoderContext context,
                   Argument<?> type,
                   Object value,
                   @Nullable String discriminator,
                   @Nullable String discriminatorValue) throws IOException {
        if (introspection == null) {
            throw new IOException("No bean introspection for " + this.type);
        }
        if (!(encoder instanceof CsvEncoder)) {
            throw new IOException("The CSV bean serializer requires a CSV encoder");
        }
        CsvEncoder csvEncoder = (CsvEncoder) encoder.encodeObject(type);
        boolean writeDiscriminator = false;
        if (discriminator != null && discriminatorValue != null) {
            writeDiscriminator = true;
            csvEncoder.encodeKey(discriminator);
            csvEncoder.encodeString(discriminatorValue);
        }
        for (int i = 0; i < columns.size(); i++) {
            String column = columns.get(i);
            if (writeDiscriminator && column.equals(discriminator)) {
                continue;
            }
            ColumnProperty property = properties.get(i);
            // A property that is hidden by the view keeps its cell, so the remaining cells of the
            // record stay aligned with the header
            Object v = property == null || !property.isWritable(context) ? null : readProperty(property.property(), value);
            csvEncoder.encodeKey(column);
            if (v == null) {
                csvEncoder.encodeNull();
            } else {
                serializeProperty(csvEncoder, context, i, v);
            }
        }
        csvEncoder.finishStructure();
    }

    /**
     * Serializes a property value by resolving its serializer from the encoder context and
     * delegating to it. A bean value is encoded as a single cell by {@link CsvEncoder}, so the
     * bean serializer does not need to know how a property is represented.
     */
    private void serializeProperty(CsvEncoder csvEncoder,
                                   Serializer.EncoderContext context,
                                   int index,
                                   Object value) throws IOException {
        Argument<?> arg = propertyArgument(index);
        if (arg == null) {
            csvEncoder.addColumn(columns.get(index), value);
            return;
        }
        Serializer<?> serializer = propertySerializer(context, index, arg);
        if (serializer == null) {
            csvEncoder.addColumn(columns.get(index), value);
            return;
        }
        serializeWith(csvEncoder, context, arg, value, serializer);
    }

    private @Nullable Serializer<?> propertySerializer(Serializer.EncoderContext context, int index, Argument<?> arg) throws IOException {
        if (propertySerializers == null) {
            return resolveSerializer(context, arg);
        }
        PropertySerializer resolved = propertySerializers[index];
        if (resolved == null) {
            resolved = new PropertySerializer(resolveSerializer(context, arg));
            propertySerializers[index] = resolved;
        }
        return resolved.serializer();
    }

    /**
     * Resolves the serializer of a property from the registry. Serializers can be bound to the
     * context of the document being encoded, so they are resolved per document instead of being
     * cached on this type-level instance, which is shared between documents and threads.
     *
     * @param context The encoder context of the current document
     * @param arg     The property argument, including its annotations
     * @return The serializer, or {@code null} when the value should be written as a raw cell
     */
    @SuppressWarnings("unchecked")
    private @Nullable Serializer<?> resolveSerializer(Serializer.EncoderContext context, Argument<?> arg) throws IOException {
        Class<?> custom = arg.getAnnotationMetadata()
            .classValue(SerdeConfig.class, SerdeConfig.SERIALIZER_CLASS).orElse(null);
        if (custom != null) {
            Serializer<Object> serializer = context.findCustomSerializer((Class<? extends Serializer<Object>>) custom);
            return serializer.createSpecific(context, (Argument<Object>) arg);
        }
        try {
            Argument<Object> objectArg = (Argument<Object>) arg;
            return CsvObjectMapper.needsCsvBeanSerde(arg.getType())
                ? beanSerializerFactory.apply(arg.getType()).forDocument()
                : context.findSerializer(objectArg).createSpecific(context, objectArg);
        } catch (Exception e) {
            // If serializer creation fails, fall back to a direct column write.
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static void serializeWith(CsvEncoder csvEncoder,
                                      Serializer.EncoderContext context,
                                      Argument<?> arg,
                                      Object value,
                                      Serializer<?> serializer) throws IOException {
        ((Serializer<Object>) serializer).serialize(csvEncoder, context, arg, value);
    }

    /**
     * Gets the {@link Argument} for the property at the given column index. The argument
     * carries the property annotations, including a property-level CSV format, so the encoder
     * can resolve the format of a bean value without the bean serializer inspecting it.
     */
    private @Nullable Argument<?> propertyArgument(int index) {
        ColumnProperty property = properties.get(index);
        return property == null ? null : property.argument();
    }

    /**
     * Applies the type a property is declared to be converted as. A property that selects a serde
     * keeps its own type.
     *
     * @param arg          The property argument
     * @param member       The member of {@link SerdeConfig} that has the type
     * @param customMember The member of {@link SerdeConfig} that has the selected serde
     * @return The argument of the type to convert as
     */
    @SuppressWarnings("java:S1452")
    static Argument<?> declaredAs(Argument<?> arg, String member, String customMember) {
        if (arg.getAnnotationMetadata().classValue(SerdeConfig.class, customMember).isPresent()) {
            return arg;
        }
        Class<?> type = arg.getAnnotationMetadata().classValue(SerdeConfig.class, member).orElse(null);
        return type == null ? arg : Argument.of(type, arg.getName(), arg.getAnnotationMetadata(), arg.getTypeParameters());
    }

    /**
     * Resolves the bean properties backing the given columns once per type, so the row path
     * reads the property directly instead of looking it up by name (which allocates an
     * {@link java.util.Optional}) for every cell of every row.
     *
     * @param introspection The bean introspection
     * @param columns       The CSV columns
     * @param propNames     The bean property names aligned with {@code columns}
     * @return The properties aligned with {@code columns}, with {@code null} for unknown properties
     *         and for properties that must not be written
     */
    private static List<@Nullable ColumnProperty> resolveProperties(BeanIntrospection<?> introspection,
                                                                   List<String> columns,
                                                                   List<String> propNames) {
        List<@Nullable ColumnProperty> properties = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            String propName = (i < propNames.size()) ? propNames.get(i) : columns.get(i);
            BeanProperty<?, ?> property = introspection.getProperty(propName).orElse(null);
            if (property == null || !isSerializable(property)) {
                properties.add(null);
            } else {
                properties.add(new ColumnProperty(
                    property,
                    declaredAs(property.asArgument(), SerdeConfig.SERIALIZE_AS, SerdeConfig.SERIALIZER_CLASS),
                    SerdeAnnotationUtil.resolveViews(introspection, property.getAnnotationMetadata())));
            }
        }
        return properties;
    }

    private static boolean isSerializable(BeanProperty<?, ?> property) {
        AnnotationMetadata metadata = property.getAnnotationMetadata();
        return !CsvIntrospection.isIgnored(property)
            && !metadata.booleanValue(SerdeConfig.class, SerdeConfig.IGNORED_SERIALIZATION).orElse(false)
            && SerdePropertyAccess.canSerialize(property, metadata);
    }

    @SuppressWarnings("unchecked")
    private static @Nullable Object readProperty(BeanProperty<?, ?> property, Object value) {
        try {
            return ((BeanProperty<Object, Object>) property).get(value);
        } catch (UnsupportedOperationException e) {
            // write-only property: skip
            return null;
        }
    }

    @Override
    public String toString() {
        return "CsvBeanSerializer[" + type.getName() + ']';
    }

    /**
     * The resolved serializer of a property.
     *
     * @param serializer The serializer, or {@code null} when the value is written as a raw cell
     */
    private record PropertySerializer(@Nullable Serializer<?> serializer) {
    }

    /**
     * The property that is written to a column.
     *
     * @param property The bean property
     * @param argument The argument the property is serialized as
     * @param views    The views the property is restricted to
     */
    @SuppressWarnings("java:S6218") // Never compared or used as a key.
    private record ColumnProperty(BeanProperty<?, ?> property, Argument<?> argument, Class<?> @Nullable [] views) {

        boolean isWritable(Serializer.EncoderContext context) {
            return views == null || context.hasView(views);
        }
    }
}
