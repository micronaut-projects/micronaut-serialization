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
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.decoder.CsvDecoder;
import io.micronaut.serde.csv.decoder.CsvLineDecoder;
import io.micronaut.serde.csv.error.CsvException;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import io.micronaut.serde.support.util.SerdeAnnotationUtil;
import io.micronaut.serde.util.SerdePropertyAccess;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * CSV-aware {@link Deserializer} for bean types. Drives {@link CsvDecoder} from
 * {@link CsvIntrospection#formatFor(Class)} so column order, renames, ignores, trim and scalar
 * conversion are honored. Bean-valued properties are handled by the decoder: this deserializer
 * only resolves the property deserializer and delegates to it.
 */
public final class CsvBeanDeserializer implements Deserializer<Object> {

    /**
     * The introspection and column mapping of a type do not depend on the document, so they
     * are resolved once per type rather than once per row.
     */
    private static final ClassValue<TypePlan> TYPE_PLANS = new ClassValue<>() {
        @Override
        protected TypePlan computeValue(Class<?> type) {
            return new TypePlan(type);
        }
    };

    private final Class<?> type;
    private final CsvLineDecoder codec;
    private final Deserializer.DecoderContext context;
    private final TypePlan plan;
    private final Map<String, PropertyDeserializer> propertyDeserializers = new HashMap<>();

    public CsvBeanDeserializer(Class<?> type, CsvLineDecoder codec, Deserializer.DecoderContext context) {
        this.type = type;
        this.codec = codec;
        this.context = context;
        this.plan = TYPE_PLANS.get(type);
    }

    @Override
    public Object deserialize(Decoder decoder, Deserializer.DecoderContext context, Argument<? super Object> type) throws IOException {
        return Objects.requireNonNull(deserializeNullable(decoder, context, type));
    }

    @Override
    @SuppressWarnings("unchecked")
    public @Nullable Object deserializeNullable(Decoder decoder, Deserializer.DecoderContext context, Argument<? super Object> type) throws IOException {
        if (decoder.decodeNull()) {
            return null;
        }
        CsvDecoder rowDecoder = openRow(decoder, type);
        BeanIntrospection<?> introspection = plan.introspection();
        if (introspection == null) {
            throw new CsvException("No bean introspection for " + this.type.getName());
        }
        // The rows are keyed by property name
        Map<String, @Nullable String> row = new LinkedHashMap<>();
        String key;
        while ((key = rowDecoder.decodeKey()) != null) {
            row.put(key, rowDecoder.decodeNull() ? null : rowDecoder.decodeString());
        }
        Object instance = introspection.instantiate(constructorValues(introspection, row, rowDecoder, context));
        for (PropertyPlan property : plan.setters()) {
            // The initial value of a property that is not read is retained
            if (!property.isReadable(context)) {
                continue;
            }
            Object value = readProperty(property, row, rowDecoder);
            if (value != null || !property.argument().isPrimitive()) {
                ((BeanProperty<Object, @Nullable Object>) property.property()).set(instance, value);
            }
        }
        return instance;
    }

    private static CsvDecoder openRow(Decoder decoder, Argument<? super Object> type) throws IOException {
        Decoder objectDecoder;
        if (decoder instanceof CsvDecoder csvDecoder && csvDecoder.isInlineValue()) {
            // A nested bean encoded inline in a single cell carries its own record. The target
            // type is only known here, so open the inline record with the argument's format.
            objectDecoder = csvDecoder.decodeInlineObject(CsvIntrospection.formatFor(type)).decodeObject(type);
        } else {
            objectDecoder = decoder.decodeObject(type);
        }
        if (objectDecoder instanceof CsvDecoder rowDecoder) {
            return rowDecoder;
        }
        throw new CsvException("The CSV bean deserializer requires a CSV decoder");
    }

    private @Nullable Object[] constructorValues(BeanIntrospection<?> introspection,
                                                 Map<String, @Nullable String> row,
                                                 CsvDecoder rowDecoder,
                                                 Deserializer.DecoderContext context) throws IOException {
        Argument<?>[] constructorArguments = introspection.getConstructorArguments();
        @Nullable Object[] args = new Object[constructorArguments.length];
        for (int i = 0; i < constructorArguments.length; i++) {
            Argument<?> argument = constructorArguments[i];
            PropertyPlan property = plan.properties().get(argument.getName());
            if (property != null && property.isReadable(context)) {
                args[i] = readProperty(property, row, rowDecoder);
            } else if (argument.isPrimitive()) {
                // A property that is not read still needs a value to construct the bean
                args[i] = defaultValue(argument.getType());
            }
        }
        return args;
    }

    private @Nullable Object readProperty(PropertyPlan property,
                                          Map<String, @Nullable String> row,
                                          CsvDecoder rowDecoder) throws IOException {
        String cell = row.get(property.property().getName());
        return cell == null ? null : decodeProperty(property, cell, rowDecoder);
    }

    private static Object defaultValue(Class<?> primitiveType) {
        return switch (primitiveType.getName()) {
            case "boolean" -> false;
            case "char" -> '\0';
            case "byte" -> (byte) 0;
            case "short" -> (short) 0;
            case "int" -> 0;
            case "long" -> 0L;
            case "float" -> 0f;
            default -> 0d;
        };
    }

    @SuppressWarnings("unchecked")
    private @Nullable Object decodeProperty(PropertyPlan property, String cell, CsvDecoder rowDecoder) throws IOException {
        BeanProperty<?, ?> bp = property.property();
        CsvFormatConfig fmt = plan.format();
        String normalized = fmt.trim() ? cell.trim() : cell;
        Argument<Object> arg = property.argument();
        PropertyDeserializer resolved = propertyDeserializers.get(bp.getName());
        if (resolved == null) {
            resolved = propertyDeserializer(arg);
            propertyDeserializers.put(bp.getName(), resolved);
        }
        Deserializer<?> deserializer = resolved.deserializer();
        if (deserializer != null) {
            // The decoder is positioned at the cell value so inherited coercion applies, and it
            // continues with the limits of the row so nested records are bounded.
            CsvFormatConfig inlineFormat = resolved.inlineFormat();
            CsvDecoder propDecoder = rowDecoder.decodeCell(
                bp.getName(), normalized, fmt.nullOnEmpty(), codec, resolved.custom() ? inlineFormat : null);
            if (inlineFormat != null && !resolved.custom()) {
                propDecoder = propDecoder.decodeInlineObject(inlineFormat);
            }
            Object result = ((Deserializer<Object>) deserializer).deserializeNullable(propDecoder, context, arg);
            if (result != null || resolved.custom()) {
                return result;
            }
        }
        var converted = context.getConversionService().convert(normalized, bp.getType());
        if (converted.isEmpty()) {
            throw new IOException("Cannot convert CSV value '" + normalized + "' for property '"
                + bp.getName() + "' to " + bp.getType().getName());
        }
        return converted.get();
    }

    /**
     * Returns whether the property is a nested bean encoded inline in a single cell. Such a
     * property carries a {@link CsvFormat} annotation and its value type is an introspected bean,
     * mirroring the encoder which only inlines nested objects.
     *
     * @param arg The property argument
     * @return {@code true} when the property value is an inline bean
     */
    private static boolean isInlineBeanProperty(Argument<?> arg) {
        return arg.getAnnotationMetadata().hasAnnotation(CsvFormat.class)
            && BeanIntrospector.SHARED.findIntrospection(arg.getType()).isPresent();
    }

    /**
     * Returns whether the property is a {@link Map} encoded inline in a single cell. A map has no
     * introspection, so its column names come from the {@link CsvFormat#columns()} of the property
     * (which are used as the keys of the resulting map, in order). Such a property is read by the
     * registered map deserializer from the inline object record instead of a raw cell.
     *
     * @param arg The property argument
     * @return {@code true} when the property is an inline map
     */
    private static boolean isInlineMapProperty(Argument<?> arg) {
        return arg.getAnnotationMetadata().hasAnnotation(CsvFormat.class)
            && Map.class.isAssignableFrom(arg.getType());
    }

    /**
     * Resolves how a property is read. The result is bound to the context of the document, like
     * this deserializer, so it is reused for all records of the document.
     *
     * @param arg The property argument
     * @return The resolved deserializer
     */
    @SuppressWarnings("unchecked")
    private PropertyDeserializer propertyDeserializer(Argument<Object> arg) throws IOException {
        Class<?> custom = arg.getAnnotationMetadata()
            .classValue(SerdeConfig.class, SerdeConfig.DESERIALIZER_CLASS).orElse(null);
        if (custom != null) {
            Deserializer<Object> deserializer = context.findCustomDeserializer((Class<? extends Deserializer<Object>>) custom);
            // The deserializer decides whether it reads the cell as text or as an object
            CsvFormatConfig inlineFormat = arg.getAnnotationMetadata().hasAnnotation(CsvFormat.class)
                ? CsvIntrospection.formatFor(arg) : null;
            return new PropertyDeserializer(deserializer.createSpecific(context, arg), inlineFormat, true);
        }
        if (isInlineBeanProperty(arg)) {
            // A nested bean annotated with @CsvFormat is encoded inline in a single cell, which is
            // parsed with the format of the property. It is always read by a CsvBeanDeserializer,
            // even if the nested type has a generated serde, which does not know the cells.
            return new PropertyDeserializer(
                new CsvBeanDeserializer(arg.getType(), codec, context), CsvIntrospection.formatFor(arg), false);
        }
        if (isInlineMapProperty(arg)) {
            // A map annotated with @CsvFormat is encoded inline as an object-shaped cell. The
            // columns of the format are the keys of the resulting map, in order. It is read by
            // the registered map deserializer, which sees the cell as an inline object record.
            return new PropertyDeserializer(
                context.findDeserializer(arg).createSpecific(context, arg), CsvIntrospection.formatFor(arg), true);
        }
        try {
            if (CsvObjectMapper.needsCsvBeanSerde(arg.getType())) {
                return new PropertyDeserializer(new CsvBeanDeserializer(arg.getType(), codec, context), null, false);
            }
            return new PropertyDeserializer(context.findDeserializer(arg).createSpecific(context, arg), null, false);
        } catch (Exception ignored) {
            // Fall back to conversion for this property
            return new PropertyDeserializer(null, null, false);
        }
    }

    /**
     * The resolved deserializer of a property.
     *
     * @param deserializer The deserializer, or {@code null} when the value is converted
     * @param inlineFormat The format of the record in the cell, or {@code null} for other values
     * @param custom       Whether the property selects the deserializer, so its result is final
     */
    private record PropertyDeserializer(@Nullable Deserializer<?> deserializer,
                                        @Nullable CsvFormatConfig inlineFormat,
                                        boolean custom) {
    }

    /**
     * The type-level CSV mapping shared by every row of a type. It holds no document state and
     * is immutable, so it can be cached per type and read from any thread.
     */
    private static final class TypePlan {

        private final @Nullable BeanIntrospection<?> introspection;
        private final CsvFormatConfig format;
        private final Map<String, PropertyPlan> properties;
        private final List<PropertyPlan> setters;

        TypePlan(Class<?> type) {
            BeanIntrospection<?> bi = BeanIntrospector.SHARED.findIntrospection(type).orElse(null);
            this.introspection = bi;
            CsvFormatConfig f = CsvIntrospection.formatFor(type);
            this.format = f;
            if (bi == null) {
                this.properties = Map.of();
                this.setters = List.of();
                return;
            }
            List<String> columns = CsvColumnResolution.resolveColumns(f, bi);
            List<String> propertyNames = CsvColumnResolution.resolvePropNames(f, bi, columns);
            Set<String> mapped = new HashSet<>(propertyNames.isEmpty() ? columns : propertyNames);
            Set<String> constructorNames = new HashSet<>();
            for (Argument<?> argument : bi.getConstructorArguments()) {
                constructorNames.add(argument.getName());
            }
            Map<String, PropertyPlan> plans = new LinkedHashMap<>();
            List<PropertyPlan> writable = new ArrayList<>();
            for (BeanProperty<?, ?> property : bi.getBeanProperties()) {
                String name = property.getName();
                AnnotationMetadata metadata = property.getAnnotationMetadata();
                if (!mapped.contains(name)
                    || CsvIntrospection.isIgnored(property)
                    || metadata.booleanValue(SerdeConfig.class, SerdeConfig.IGNORED_DESERIALIZATION).orElse(false)
                    || !SerdePropertyAccess.canDeserialize(metadata)) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                PropertyPlan plan = new PropertyPlan(
                    property,
                    (Argument<Object>) CsvBeanSerializer.declaredAs(
                        property.asArgument(), SerdeConfig.DESERIALIZE_AS, SerdeConfig.DESERIALIZER_CLASS),
                    SerdeAnnotationUtil.resolveViews(bi, metadata)
                );
                plans.put(name, plan);
                if (!constructorNames.contains(name) && !property.isReadOnly()) {
                    writable.add(plan);
                }
            }
            this.properties = Map.copyOf(plans);
            this.setters = List.copyOf(writable);
        }

        @SuppressWarnings("java:S1452")
        @Nullable BeanIntrospection<?> introspection() {
            return introspection;
        }

        CsvFormatConfig format() {
            return format;
        }

        /**
         * Returns the properties that can be read from CSV by name.
         */
        Map<String, PropertyPlan> properties() {
            return properties;
        }

        /**
         * Returns the properties that are set after the bean has been constructed.
         */
        List<PropertyPlan> setters() {
            return setters;
        }
    }

    /**
     * A property that has a CSV column.
     *
     * @param property The bean property
     * @param argument The property argument
     * @param views    The views the property is restricted to
     */
    @SuppressWarnings("java:S6218") // Never compared or used as a key.
    private record PropertyPlan(BeanProperty<?, ?> property,
                                Argument<Object> argument,
                                Class<?> @Nullable [] views) {

        boolean isReadable(Deserializer.DecoderContext context) {
            return views == null || context.hasView(views);
        }
    }
}
