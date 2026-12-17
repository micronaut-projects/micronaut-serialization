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

import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.decoder.CsvDecoder;
import io.micronaut.serde.csv.decoder.CsvLineDecoder;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private final LimitingStream.RemainingLimits limits;

    public CsvBeanDeserializer(Class<?> type, CsvLineDecoder codec, Deserializer.DecoderContext context) {
        this(type, codec, context, LimitingStream.DEFAULT_LIMITS);
    }

    /**
     * Creates a deserializer that propagates the mapper-configured stream limits to the row and
     * property decoders it creates, so nesting depth and element limits apply consistently.
     *
     * @param type The bean type
     * @param codec The CSV line decoder
     * @param context The deserializer context
     * @param limits The stream limits to propagate
     */
    public CsvBeanDeserializer(Class<?> type, CsvLineDecoder codec, Deserializer.DecoderContext context,
                               LimitingStream.RemainingLimits limits) {
        this.type = type;
        this.codec = codec;
        this.context = context;
        this.limits = limits;
        this.plan = TYPE_PLANS.get(type);
    }

    @Override
    public Object deserialize(Decoder decoder, Deserializer.DecoderContext context, Argument<? super Object> type) throws IOException {
        return java.util.Objects.requireNonNull(deserializeNullable(decoder, context, type));
    }

    @Override
    @SuppressWarnings("unchecked")
    public @Nullable Object deserializeNullable(Decoder decoder, Deserializer.DecoderContext context, Argument<? super Object> type) throws IOException {
        if (decoder.decodeNull()) {
            return null;
        }
        Decoder objectDecoder;
        if (decoder instanceof CsvDecoder csvDecoder && csvDecoder.isInlineValue()) {
            // A nested bean encoded inline in a single cell carries its own record. The target
            // type is only known here, so open the inline record with the argument's format.
            objectDecoder = csvDecoder.decodeInlineObject(CsvIntrospection.formatFor(type)).decodeObject(type);
        } else {
            objectDecoder = decoder.decodeObject(type);
        }
        BeanIntrospection<?> introspection = plan.introspection();
        if (introspection == null) {
            throw new IOException("No bean introspection for " + this.type);
        }
        Map<String, @Nullable String> row = new LinkedHashMap<>();
        String key;
        while ((key = objectDecoder.decodeKey()) != null) {
            row.put(key, objectDecoder.decodeNull() ? null : objectDecoder.decodeString());
        }
        Map<String, String> propToCol = plan.propToColumn();
        if (propToCol.isEmpty() && !row.isEmpty()) {
            // fall back to row keys
            propToCol = new LinkedHashMap<>();
            List<String> cols = new ArrayList<>(row.keySet());
            for (String col : cols) {
                propToCol.put(col, col);
            }
        }
        Map<String, @Nullable Object> valueByPropName = new LinkedHashMap<>();
        List<BeanProperty<?, ?>> props = plan.props();
        for (BeanProperty<?, ?> bp : props) {
            String propName = bp.getName();
            String col = propToCol.get(propName);
            if (col == null) {
                valueByPropName.put(propName, null);
                continue;
            }
            String cell = row.get(col);
            if (cell == null) {
                cell = row.get(propName);
            }
            valueByPropName.put(propName, cell == null ? null : decodeProperty(bp, cell));
        }
        // Assemble constructor arguments in the order of constructor arguments,
        // then set remaining writable properties. This handles immutable beans
        // where constructor parameter order differs from property declaration order.
        List<Argument<?>> ctorArgs = new ArrayList<>();
        List<BeanProperty<?, ?>> ctorProps = new ArrayList<>();
        // Get constructor arguments in declaration order
        for (Argument<?> ctorArg : introspection.getConstructorArguments()) {
            String propName = ctorArg.getName();
            ctorArgs.add(ctorArg);
            BeanProperty<?, ?> bp = plan.propMap().get(propName);
            if (bp != null) {
                ctorProps.add(bp);
            }
        }
        @Nullable Object[] args = new Object[ctorArgs.size()];
        for (int i = 0; i < ctorArgs.size(); i++) {
            args[i] = valueByPropName.get(ctorArgs.get(i).getName());
        }
        Object instance;
        boolean fallbackUsed = false;
        try {
            instance = introspection.instantiate(args);
        } catch (io.micronaut.core.reflect.exception.InstantiationException e) {
            fallbackUsed = true;
            try {
                instance = introspection.instantiate(new Object[0]);
                // Set constructor properties
                for (int i = 0; i < ctorArgs.size(); i++) {
                    String propName = ctorArgs.get(i).getName();
                    Object v = args[i];
                    BeanProperty<?, ?> bp = plan.propMap().get(propName);
                    if (bp != null) {
                        try {
                            ((BeanProperty<Object, Object>) bp).set(instance, v);
                        } catch (UnsupportedOperationException _ignored) {
                            // read-only property: skip
                        }
                    }
                }
                // Set remaining writable properties not covered by constructor
                for (BeanProperty<?, ?> bp : props) {
                    String propName = bp.getName();
                    if (ctorProps.contains(bp) || CsvColumnResolution.isIgnored(bp)) {
                        continue;
                    }
                    Object v = valueByPropName.get(propName);
                    try {
                        ((BeanProperty<Object, Object>) bp).set(instance, v);
                    } catch (UnsupportedOperationException _ignored) {
                        // read-only property: skip
                    }
                }
            } catch (Exception e2) {
                Object[] defaults = new Object[args.length];
                System.arraycopy(args, 0, defaults, 0, args.length);
                try {
                    instance = introspection.instantiate(defaults);
                } catch (Exception e3) {
                    instance = introspection.instantiate(new Object[0]);
                    for (int i = 0; i < ctorArgs.size(); i++) {
                        String propName = ctorArgs.get(i).getName();
                        Object v = defaults[i];
                        BeanProperty<?, ?> bp = plan.propMap().get(propName);
                        if (bp != null) {
                            try {
                                ((BeanProperty<Object, Object>) bp).set(instance, v);
                            } catch (UnsupportedOperationException _) {
                            }
                        }
                    }
                    for (BeanProperty<?, ?> bp : props) {
                        if (ctorProps.contains(bp) || CsvColumnResolution.isIgnored(bp)) {
                            continue;
                        }
                        Object v = valueByPropName.get(bp.getName());
                        try {
                            ((BeanProperty<Object, Object>) bp).set(instance, v);
                        } catch (UnsupportedOperationException _) {
                        }
                    }
                }
            }
        }
        // A bean instantiated through its no-arg constructor has no constructor arguments, so
        // writable properties must be applied here. The fallback path already set them.
        if (!fallbackUsed) {
            for (BeanProperty<?, ?> bp : props) {
                if (ctorProps.contains(bp) || CsvColumnResolution.isIgnored(bp)) {
                    continue;
                }
                try {
                    ((BeanProperty<Object, Object>) bp).set(instance, valueByPropName.get(bp.getName()));
                } catch (UnsupportedOperationException _) {
                    // read-only property: skip
                }
            }
        }
        return instance;
    }

    private Object decodeProperty(BeanProperty<?, ?> bp, String cell) throws IOException {
        CsvFormatConfig fmt = plan.format();
        String normalized = fmt.trim() ? cell.trim() : cell;
        Deserializer<?> deserializer = propertyDeserializer(bp);
        Argument<Object> arg = plan.propArguments().get(bp.getName());
        if (deserializer != null && arg != null) {
            CsvDecoder propDecoder = CsvDecoder.forRow(Map.of(bp.getName(), normalized), fmt.nullOnEmpty(), codec, this.limits);
            // Position the decoder at the cell value so inherited coercion applies.
            propDecoder.nextToken(); // START_OBJECT -> KEY
            propDecoder.nextToken(); // KEY -> STRING
            Object result;
            if (isInlineBeanProperty(arg)) {
                // A nested bean annotated with @CsvFormat is encoded inline in a single cell.
                // Parse the cell using the property's format and hand the nested deserializer a
                // decoder positioned at the resulting record. Always use CsvBeanDeserializer for
                // inline beans to ensure CSV token stream compatibility, even if the nested type
                // has a generated serde (which expects JSON tokens).
                // The nested bean is one level deeper, so it gets child limits: the mapper's
                // maximum nesting depth is enforced per level.
                LimitingStream.RemainingLimits child = propDecoder.nestedLimits();
                CsvDecoder inlineDecoder = propDecoder.decodeInlineObject(CsvIntrospection.formatFor(arg), child);
                Deserializer<?> inlineDeserializer = new CsvBeanDeserializer(arg.getType(), codec, context, child);
                result = inlineDeserializer.deserializeNullable(inlineDecoder, context, arg);
            } else {
                result = deserializer.deserializeNullable(propDecoder, context, arg);
            }
            if (result != null) {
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
     * Resolves the deserializer of a property. Deserializers are bound to the context of the
     * row being decoded, and each property is decoded at most once per row, so the result is
     * used directly instead of being cached.
     *
     * @param bp The bean property
     * @return The deserializer, or {@code null} when the property falls back to conversion
     */
    private @Nullable Deserializer<?> propertyDeserializer(BeanProperty<?, ?> bp) {
        Argument<Object> arg = plan.propArguments().get(bp.getName());
        if (arg == null) {
            return null;
        }
        try {
            if (CsvObjectMapper.needsCsvBeanSerde(arg.getType())) {
                return new CsvBeanDeserializer(arg.getType(), codec, context, this.limits);
            }
            return context.findDeserializer(arg).createSpecific(context, arg);
        } catch (Exception ignored) {
            // Fall back to conversion for this property
            return null;
        }
    }

    /**
     * The type-level CSV mapping shared by every row of a type. It holds no document state and
     * is immutable, so it can be cached per type and read from any thread.
     */
    private static final class TypePlan {

        private final @Nullable BeanIntrospection<?> introspection;
        private final CsvFormatConfig format;
        private final Map<String, String> propToColumn;
        private final Map<String, BeanProperty<?, ?>> propMap;
        private final List<BeanProperty<?, ?>> props;
        private final Map<String, Argument<Object>> propArguments;

        @SuppressWarnings("unchecked")
        TypePlan(Class<?> type) {
            BeanIntrospection<?> bi = BeanIntrospector.SHARED.findIntrospection(type).orElse(null);
            this.introspection = bi;
            CsvFormatConfig f = CsvIntrospection.formatFor(type);
            this.format = f;
            List<String> cols;
            List<String> pNames;
            if (bi == null) {
                cols = new ArrayList<>(f.columns());
                pNames = new ArrayList<>(f.propertyNames());
            } else {
                cols = CsvColumnResolution.resolveColumns(f, bi);
                pNames = CsvColumnResolution.resolvePropNames(f, bi, cols);
            }
            Map<String, String> ptc = new LinkedHashMap<>();
            for (int i = 0; i < cols.size(); i++) {
                String col = cols.get(i);
                String propName = (i < pNames.size()) ? pNames.get(i) : col;
                ptc.put(propName, col);
            }
            this.propToColumn = Map.copyOf(ptc);
            Map<String, BeanProperty<?, ?>> pm = new LinkedHashMap<>();
            Map<String, Argument<Object>> args = new LinkedHashMap<>();
            if (bi != null) {
                for (BeanProperty<?, ?> bp : bi.getBeanProperties()) {
                    pm.put(bp.getName(), bp);
                    args.put(bp.getName(), (Argument<Object>) bp.asArgument());
                }
            }
            this.propMap = Map.copyOf(pm);
            this.propArguments = Map.copyOf(args);
            this.props = bi == null ? List.of() : List.copyOf(bi.getBeanProperties());
        }

        @Nullable BeanIntrospection<?> introspection() {
            return introspection;
        }

        CsvFormatConfig format() {
            return format;
        }

        Map<String, String> propToColumn() {
            return propToColumn;
        }

        Map<String, BeanProperty<?, ?>> propMap() {
            return propMap;
        }

        List<BeanProperty<?, ?>> props() {
            return props;
        }

        Map<String, Argument<Object>> propArguments() {
            return propArguments;
        }
    }
}
