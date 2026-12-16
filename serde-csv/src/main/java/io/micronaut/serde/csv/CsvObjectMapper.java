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
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.annotation.CsvProperty;
import io.micronaut.serde.csv.decoder.CsvDecoder;
import io.micronaut.serde.csv.decoder.CsvStreamDecoder;
import io.micronaut.serde.csv.encoder.CsvColumnLayout;
import io.micronaut.serde.csv.encoder.CsvEncoder;
import io.micronaut.serde.csv.error.CsvException;
import io.micronaut.serde.csv.error.CsvShapeException;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import io.micronaut.serde.csv.mapper.CsvRecordMappings;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.CoercionPolicy;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.support.util.JsonNodeDecoder;
import io.micronaut.serde.support.util.JsonNodeEncoder;
import io.micronaut.serde.support.util.JsonViewUtil;
import io.micronaut.serde.support.util.SubtypeInfo;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * CSV implementation of {@link ObjectMapper}. Provides convenience methods mirroring
 * the legacy CsvMapper API and delegates encoding and decoding to backend-specific
 * encoder and decoder implementations.
 *
 * @since 3.2.5
 */
@SuppressWarnings("checkstyle:DesignForExtension")
public abstract class CsvObjectMapper implements ObjectMapper {

    /**
     * The default charset used when reading or writing CSV without an explicit charset.
     */
    public static final Charset DEFAULT_CHARSET = StandardCharsets.UTF_8;

    private static final ThreadLocal<ByteArrayOutputStream> BUFFER = ThreadLocal.withInitial(() -> new ByteArrayOutputStream(256));

    /**
     * Resolves whether a type needs the CSV-aware runtime serde instead of the serde the
     * registry would select. The registry serdes only understand property keys, while CSV
     * column names, ordering, ignores and inline cells are expressed by {@link CsvFormat}
     * and {@link CsvProperty}. Types without those annotations are key/value compatible with
     * CSV and are handled entirely by the registry.
     */
    private static final ClassValue<Boolean> NEEDS_CSV_BEAN_SERDE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return resolveNeedsCsvBeanSerde(type);
        }
    };

    protected final SerdeRegistry registry;
    @Nullable
    protected final SerdeConfiguration serdeConfiguration;
    @Nullable
    protected final Class<?> view;
    protected final LimitingStream.RemainingLimits streamLimits;
    protected final CoercionPolicy coercionPolicy;

    /**
     * CSV serializers are stateless, so they are cached per type instead of being created for
     * every row. Deserializers are not cached because they are bound to the context of a row.
     *
     * <p>A {@link ClassValue} is used instead of a map so the cached serializers are released
     * together with the classes they describe, instead of pinning application classes (and their
     * class loaders) for the lifetime of this mapper bean.</p>
     */
    private final ClassValue<CsvBeanSerializer> csvBeanSerializers = new ClassValue<>() {
        @Override
        protected CsvBeanSerializer computeValue(Class<?> type) {
            return new CsvBeanSerializer(type, csvBeanSerializers::get);
        }
    };

    protected CsvObjectMapper(SerdeRegistry registry,
                            @Nullable SerdeConfiguration serdeConfiguration,
                            @Nullable Class<?> view) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.serdeConfiguration = serdeConfiguration;
        this.view = view;
        this.streamLimits = serdeConfiguration == null
            ? LimitingStream.DEFAULT_LIMITS
            : LimitingStream.limitsFromConfiguration(serdeConfiguration);
        try (Deserializer.DecoderContext context = registry.newDecoderContext(view)) {
            this.coercionPolicy = CoercionPolicy.fromConfiguration(context.getDeserializationConfiguration().orElse(null));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public SerdeRegistry getSerdeRegistry() {
        return registry;
    }

    @Override
    public ObjectMapper cloneWithViewClass(Class<?> viewClass) {
        SerdeRegistry cloned = registry.cloneWithConfiguration(serdeConfiguration, null, null);
        return newCsvObjectMapper(cloned, serdeConfiguration, viewClass);
    }

    @Override
    public ObjectMapper cloneWithConfiguration(@Nullable SerdeConfiguration configuration,
                                                @Nullable SerializationConfiguration serializationConfiguration,
                                                @Nullable DeserializationConfiguration deserializationConfiguration) {
        return cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration, null);
    }

    @Override
    public ObjectMapper cloneWithConfiguration(@Nullable SerdeConfiguration configuration,
                                                @Nullable SerializationConfiguration serializationConfiguration,
                                                @Nullable DeserializationConfiguration deserializationConfiguration,
                                                @Nullable SerdeIntrospections introspections) {
        SerdeConfiguration effective = configuration == null ? serdeConfiguration : configuration;
        SerdeRegistry cloned = introspections == null
            ? registry.cloneWithConfiguration(effective, serializationConfiguration, deserializationConfiguration)
            : registry.cloneWithConfiguration(effective, serializationConfiguration, deserializationConfiguration, introspections);
        return newCsvObjectMapper(cloned, effective, view);
    }

    protected abstract CsvObjectMapper newCsvObjectMapper(SerdeRegistry registry,
                                                          @Nullable SerdeConfiguration configuration,
                                                          @Nullable Class<?> view);

    protected abstract Encoder newEncoder(OutputStream outputStream, Charset charset);

    protected abstract Encoder newEncoder(Writer writer);

    protected abstract Decoder newDecoder(InputStream inputStream, Charset charset);

    protected abstract Decoder newDecoder(Reader reader);

    /**
     * Returns the stream limits configured for this mapper. Used by backend decoders
     * to enforce nesting depth limits.
     *
     * @return The configured stream limits
     */
    protected LimitingStream.RemainingLimits streamLimits() {
        return streamLimits;
    }

    /**
     * Encodes logical cell values using the backend CSV library.
     *
     * @param format The resolved CSV format
     * @param cells  The logical cell values
     * @return The encoded record without a trailing line separator
     * @throws IOException If the record cannot be encoded
     */
    protected abstract String encodeCsvLine(CsvFormatConfig format, List<@Nullable String> cells) throws IOException;

    /**
     * Decodes one record using the backend CSV library.
     *
     * @param format The resolved CSV format
     * @param line   The encoded record
     * @return The logical cell values
     * @throws IOException If the record cannot be decoded
     */
    protected abstract List<@Nullable String> decodeCsvLine(CsvFormatConfig format, String line) throws IOException;

    @Override
    public <T> @Nullable T readValueFromTree(JsonNode tree, Argument<T> type) throws IOException {
        JsonNodeDecoder decoder = JsonNodeDecoder.create(tree, streamLimits, coercionPolicy);
        // Pass the buffered decoder directly to deserializeRow. The deserializers
        // will call decodeObject() which properly enters the object structure
        // and returns a JsonObjectNodeDecoder for reading keys.
        return deserializeRow(decoder, type);
    }

    @Override
    public <T> @Nullable T readValue(InputStream inputStream, Argument<T> type) throws IOException {
        return readValue(inputStream, DEFAULT_CHARSET, type);
    }

    public <T> @Nullable T readValue(InputStream inputStream, Charset charset, Argument<T> type) throws IOException {
        CsvFormatConfig format = CsvIntrospection.formatFor(type.getType());
        CsvFormat.Shape shape = format.shape();
        if (shape == CsvFormat.Shape.INFER) {
            shape = CsvFormat.Shape.SINGLE;
        }
        if (shape == CsvFormat.Shape.MULTI && !Iterable.class.isAssignableFrom(type.getType())) {
            // MULTI means every record maps to a collection element, which a single-value
            // read cannot return. Fail fast instead of silently returning the first row.
            throw new CsvShapeException(
                "MULTI shape requires an Iterable target; use readValues() to read " + type.getType().getName(),
                CsvFormat.Shape.MULTI, 2, null);
        }
        try (CsvStreamDecoder decoder = (CsvStreamDecoder) newDecoder(inputStream, charset)) {
            if (!decoder.hasNextRow(type)) {
                return null;
            }
            // Hoist DecoderContext and deserializer creation out of the per-row loop
            Deserializer.DecoderContext context = registry.newDecoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view));
            try (context) {
                Deserializer<? extends T> deserializer = createDeserializer(context, type);
                T result = deserializeRow(decoder, type, context, deserializer);
                // Enforce shape: SINGLE rejects a second record. FIRST ignores additional
                // records; MULTI on an Iterable type is read element-by-element by the
                // deserializer (and rejected above for non-Iterable types).
                if (shape == CsvFormat.Shape.SINGLE && decoder.hasNextRow(type)) {
                    throw new CsvShapeException(CsvFormat.Shape.SINGLE, 2);
                }
                return result;
            }
        }
    }

    @Override
    public <T> @Nullable T readValue(byte[] byteArray, Argument<T> type) throws IOException {
        return readValue(new ByteArrayInputStream(byteArray), type);
    }

    @Override
    public JsonNode writeValueToTree(@Nullable Object value) throws IOException {
        if (value == null) {
            return JsonNode.nullNode();
        }
        JsonNodeEncoder encoder = JsonNodeEncoder.create(streamLimits);
        serializeRuntimeTyped(encoder, value);
        return encoder.getCompletedValue();
    }

    @Override
    public <T> JsonNode writeValueToTree(Argument<T> type, @Nullable T value) throws IOException {
        if (value == null) {
            return JsonNode.nullNode();
        }
        JsonNodeEncoder encoder = JsonNodeEncoder.create(streamLimits);
        serialize(encoder, value, type);
        return encoder.getCompletedValue();
    }

    @Override
    public void writeValue(OutputStream outputStream, @Nullable Object object) throws IOException {
        if (object == null) {
            return;
        }
        writeValuesWithHeader(outputStream, List.of(object), Argument.of(object.getClass()), null, DEFAULT_CHARSET);
    }

    @Override
    public <T> void writeValue(OutputStream outputStream, Argument<T> type, @Nullable T object) throws IOException {
        if (object == null) {
            return;
        }
        CsvFormatConfig format = CsvIntrospection.formatFor(type.getType());
        try (Encoder encoder = newEncoder(outputStream, DEFAULT_CHARSET)) {
            if (encoder instanceof CsvEncoder csvEncoder) {
                csvEncoder.setLineEncoder(this::encodeCsvLine);
                csvEncoder.configure(format);
                if (format.writeHeader()) {
                    List<String> headerCols = !format.columns().isEmpty()
                        ? format.columns()
                        : format.propertyNames();
                    if (!headerCols.isEmpty()) {
                        csvEncoder.writeHeader(headerCols);
                    }
                }
            }
            serialize(encoder, object, type);
        }
    }

    public <T> void writeValue(OutputStream outputStream, Argument<T> type, @Nullable T object, Charset charset) throws IOException {
        if (object == null) {
            return;
        }
        CsvFormatConfig format = CsvIntrospection.formatFor(type.getType());
        try (Encoder encoder = newEncoder(outputStream, charset)) {
            if (encoder instanceof CsvEncoder csvEncoder) {
                csvEncoder.setLineEncoder(this::encodeCsvLine);
                csvEncoder.configure(format);
                if (format.writeHeader()) {
                    List<String> headerCols = !format.columns().isEmpty()
                        ? format.columns()
                        : format.propertyNames();
                    if (!headerCols.isEmpty()) {
                        csvEncoder.writeHeader(headerCols);
                    }
                }
            }
            serialize(encoder, object, type);
        }
    }

    public void writeValue(OutputStream outputStream, @Nullable Object object, Charset charset) throws IOException {
        if (object == null) {
            return;
        }
        writeValuesWithHeader(outputStream, List.of(object), Argument.of(object.getClass()), null, charset);
    }

    @SuppressWarnings("NullAway")
    public void writeValues(OutputStream outputStream, Iterable<?> values) throws IOException {
        writeValuesWithHeader(outputStream, values, null, null, DEFAULT_CHARSET);
    }

    @SuppressWarnings("NullAway")
    public void writeValues(OutputStream outputStream, Iterable<?> values, Charset charset) throws IOException {
        writeValuesWithHeader(outputStream, values, null, null, charset);
    }

    // Legacy API without header for test compatibility
    public <T> void writeValues(OutputStream out, Charset charset,
                                Argument<T> elementType, Iterable<? extends T> values) throws IOException {
        CsvFormatConfig format = CsvIntrospection.formatFor(elementType);
        List<String> headerCols = !format.columns().isEmpty() ? format.columns() : format.propertyNames();
        CsvHeader header = format.writeHeader() && !headerCols.isEmpty()
            ? new CsvHeader(headerCols, format.header())
            : null;
        writeValuesWithHeader(out, values, elementType, header, CsvListOptions.DEFAULT, charset);
    }

    // Header-aware API
    public <T> void writeValues(OutputStream out, Charset charset,
                                Argument<T> elementType, Iterable<? extends T> values,
                                CsvHeader header) throws IOException {
        writeValuesWithHeader(out, values, elementType, header, CsvListOptions.DEFAULT, charset);
    }

    public <T> void writeValues(OutputStream out, Charset charset,
                                Argument<T> elementType, Iterable<? extends T> values,
                                CsvHeader header, CsvListOptions options) throws IOException {
        writeValuesWithHeader(out, values, elementType, header, options, charset);
    }

    public <T> void writeValues(Writer writer,
                                Argument<T> elementType, Iterable<? extends T> values,
                                CsvHeader header) throws IOException {
        writeValuesWithHeader(writer, values, elementType, header, CsvListOptions.DEFAULT);
    }

    public <T> void writeValues(Writer writer,
                                Argument<T> elementType, Iterable<? extends T> values,
                                CsvHeader header, CsvListOptions options) throws IOException {
        writeValuesWithHeader(writer, values, elementType, header, options);
    }

    private <T> void writeValuesWithHeader(OutputStream outputStream,
                              Iterable<? extends T> values,
                              Argument<T> elementType,
                              @Nullable CsvHeader header,
                              CsvListOptions options,
                              Charset charset) throws IOException {
        writeValuesInternal(
            values,
            elementType,
            header,
            options,
            () -> newEncoder(outputStream, charset)
        );
    }

    private <T> void writeValuesWithHeader(Writer writer,
                              Iterable<? extends T> values,
                              Argument<T> elementType,
                              @Nullable CsvHeader header,
                              CsvListOptions options) throws IOException {
        writeValuesInternal(
            values,
            elementType,
            header,
            options,
            () -> newEncoder(writer)
        );
    }

    private <T> void writeValuesInternal(Iterable<? extends T> values,
                                         Argument<T> elementType,
                                         @Nullable CsvHeader header,
                                         CsvListOptions options,
                                         EncoderSupplier encoderSupplier) throws IOException {
        CsvFormatConfig format = CsvIntrospection.formatFor(elementType);
        try (Encoder encoder = encoderSupplier.get()) {
            if (encoder instanceof CsvEncoder csvEncoder) {
                csvEncoder.setLineEncoder(this::encodeCsvLine);
                csvEncoder.configure(format);
                // Configure column projection for heterogeneous lists. Only when there are
                // columns to project onto; an empty column set disables projection (legacy
                // append mode) so values are not silently dropped.
                List<String> cols = header != null ? header.columns() : format.columns();
                if (!cols.isEmpty()) {
                    List<String> propNames = cols;
                    if (!format.propertyNames().isEmpty() && format.propertyNames().size() == cols.size()) {
                        propNames = format.propertyNames();
                    }
                    CsvColumnLayout layout = CsvColumnLayout.of(cols, propNames, options.unknownColumns());
                    csvEncoder.configureColumns(layout);
                }
                if (header != null) {
                    if (header.writeHeader()) {
                        csvEncoder.writeHeader(cols);
                    }
                } else if (format.writeHeader()) {
                    // No explicit header passed, but the format requests one:
                    // use explicit columns if configured, otherwise property names.
                    List<String> headerCols = !cols.isEmpty() ? cols : format.propertyNames();
                    if (!headerCols.isEmpty()) {
                        csvEncoder.writeHeader(headerCols);
                    }
                }
            }
            try (Serializer.EncoderContext context = registry.newEncoderContext(JsonViewUtil.extractView(serdeConfiguration, elementType, view))) {
                Serializer<? super T> declaredSerializer = null;
                boolean isPolymorphic = hasSubtypes(elementType.getType());
                if (isPolymorphic) {
                    // For polymorphic parents, always use the registry serializer (RuntimeTypeSerializer)
                    // which emits the discriminator and delegates to the runtime subtype serializer.
                    // This preserves subtype-only fields while still writing the discriminator column.
                    declaredSerializer = context.findSerializer(elementType).createSpecific(context, elementType);
                }
                // Single-slot per-row serializer cache by runtime value class for non-heterogeneous
                // iterables (matches legacy writeValuesLegacy). Resolving only the declared serializer
                // breaks List<Map> data declared as String, where each row's runtime class differs.
                Serializer<Object> cachedSerializer = null;
                Class<?> cachedType = null;
                Argument<Object> cachedArgument = null;

                for (T value : values) {
                    requireWritable(value);
                    try {
                        if (encoder instanceof CsvEncoder csvEncoder) {
                            csvEncoder.setCurrentRowSubtype(value.getClass());
                        }
                        if (declaredSerializer != null) {
                            declaredSerializer.serialize(encoder, context, elementType, value);
                        } else {
                            Class<?> valueType = value.getClass();
                            if (valueType == cachedType && cachedSerializer != null && cachedArgument != null) {
                                cachedSerializer.serialize(encoder, context, cachedArgument, value);
                            } else {
                                @SuppressWarnings("unchecked")
                                Argument<Object> valueArg = (Argument<Object>) Argument.of(valueType);
                                Serializer<Object> serializer = resolveSerializer(encoder, valueType, valueArg, context);
                                cachedSerializer = serializer;
                                cachedType = valueType;
                                cachedArgument = valueArg;
                                serializer.serialize(encoder, context, valueArg, value);
                            }
                        }
                    } catch (IOException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new CsvException("Failed to serialize " + elementType.getType().getName() + ": " + e.getMessage(), e);
                    }
                }
            }
        }
    }

    private boolean hasSubtypes(Class<?> type) {
        try {
            @SuppressWarnings("unchecked")
            Collection<BeanIntrospection<?>> subtypes = (Collection<BeanIntrospection<?>>)
                registry.getDeserializableSubtypes(type);
            return !subtypes.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    // Legacy header-less paths (used by tests and CsvMessageHandler homogeneous case)
    private void writeValuesWithHeader(OutputStream outputStream,
                             Iterable<?> values,
                             Argument<?> elementType,
                             @Nullable Collection<String> header,
                             Charset charset) throws IOException {
        writeValuesLegacy(values, elementType, () -> newEncoder(outputStream, charset), header);
    }

    private void writeValuesWithHeader(Writer writer,
                                       Iterable<?> values,
                                       Argument<?> elementType,
                                       @Nullable Collection<String> header) throws IOException {
        writeValuesLegacy(writer, values, elementType, header);
    }

    private void writeValuesLegacy(Iterable<?> values,
                                   Argument<?> elementType,
                                   EncoderSupplier encoderSupplier,
                                   @Nullable Collection<String> header) throws IOException {
        Iterator<?> iterator = values.iterator();
        if (!iterator.hasNext()) {
            return;
        }
        Object first = iterator.next();
        requireWritable(first);
        Class<?> firstType = elementType != null ? elementType.getType() : first.getClass();
        CsvFormatConfig format = CsvIntrospection.formatFor(firstType);
        try (Encoder encoder = encoderSupplier.get()) {
            if (encoder instanceof CsvEncoder csvEncoder) {
                csvEncoder.setLineEncoder(this::encodeCsvLine);
                csvEncoder.configure(format);
                if (header != null && !header.isEmpty()) {
                    List<String> cols = new ArrayList<>(header);
                    csvEncoder.writeHeader(cols);
                    // Configure column projection so rows are written in header order (F1)
                    List<String> propNames = cols;
                    if (!format.propertyNames().isEmpty() && format.propertyNames().size() == cols.size()) {
                        propNames = format.propertyNames();
                    }
                    CsvColumnLayout layout = CsvColumnLayout.of(cols, propNames, CsvUnknownColumnPolicy.IGNORE);
                    csvEncoder.configureColumns(layout);
                } else if (format.writeHeader()) {
                    // Write a header row when the format requests one (PRESENT).
                    // Use explicit columns if configured, otherwise fall back to property names
                    // so that round-trip (write then read with the same type) works.
                    List<String> headerCols = !format.columns().isEmpty()
                        ? format.columns()
                        : format.propertyNames();
                    if (!headerCols.isEmpty()) {
                        csvEncoder.writeHeader(headerCols);
                    }
                }
            }
            // Hoist EncoderContext and serializer creation out of the per-row loop
            try (Serializer.EncoderContext context = registry.newEncoderContext(
                    JsonViewUtil.extractView(serdeConfiguration, elementType != null ? elementType : Argument.of(firstType), view))) {
                // Cache last serializer for homogeneous iterables (single-slot cache)
                Serializer<Object> cachedSerializer = null;
                Class<?> cachedType = firstType;
                Argument<Object> cachedArgument = (Argument<Object>) Argument.of(firstType);
                Serializer<Object> serializer = resolveSerializer(encoder, firstType, cachedArgument, context);
                cachedSerializer = serializer;
                serializer.serialize(encoder, context, cachedArgument, first);

                while (iterator.hasNext()) {
                    Object value = iterator.next();
                    requireWritable(value);
                    Class<?> valueType = value.getClass();
                    if (valueType == cachedType && cachedSerializer != null && cachedArgument != null) {
                        cachedSerializer.serialize(encoder, context, cachedArgument, value);
                    } else {
                        Argument<Object> valueArg = (Argument<Object>) Argument.of(valueType);
                        serializer = resolveSerializer(encoder, valueType, valueArg, context);
                        cachedSerializer = serializer;
                        cachedType = valueType;
                        cachedArgument = valueArg;
                        serializer.serialize(encoder, context, valueArg, value);
                    }
                }
            }
        }
    }

    private Serializer<Object> resolveSerializer(Encoder encoder, Class<?> valueType, Argument<Object> valueArg, Serializer.EncoderContext context) throws IOException {
        if (encoder instanceof CsvEncoder && NEEDS_CSV_BEAN_SERDE.get(valueType)) {
            return csvBeanSerializers.get(valueType);
        }
        return context.findSerializer(valueArg).createSpecific(context, valueArg);
    }

    private static void requireWritable(@Nullable Object value) throws IOException {
        if (value == null) {
            throw new CsvException("Cannot write null record");
        }
        if (value instanceof Map<?, ?> map) {
            // Iterate the keys: containsKey(null) throws NPE for immutable maps
            // (e.g. Map.of()) whose containsKey does not accept a null key.
            for (Object key : map.keySet()) {
                if (key == null) {
                    throw new CsvException("Cannot write null map key");
                }
            }
        }
    }

    public <T> Iterable<T> readValues(InputStream inputStream, Argument<T> elementType) throws IOException {
        return readValues(inputStream, DEFAULT_CHARSET, elementType);
    }

    public <T> Iterable<T> readValues(InputStream inputStream, Charset charset, Argument<T> elementType) {
        CsvFormatConfig format = CsvIntrospection.formatFor(elementType.getType());
        CsvFormat.Shape shape = format.shape();
        if (shape == CsvFormat.Shape.INFER) {
            shape = CsvFormat.Shape.MULTI;
        }
        final CsvFormat.Shape resolvedShape = shape;
        // Create decoder lazily per iterator to support multiple iterations on re-readable sources
        // (for InputStream this is a one-shot; caller must provide fresh stream per iteration)
        return () -> {
            CsvStreamDecoder decoder = (CsvStreamDecoder) newDecoder(inputStream, charset);
            return new CsvRowIterator<>(decoder, elementType, resolvedShape, null, false, CsvRowTypeResolver.none(), CsvListOptions.DEFAULT);
        };
    }

    // Header-aware read API
    public <T> Iterable<T> readValues(InputStream in, Charset charset,
                                      Argument<T> elementType, CsvHeader header) {
        return readValues(in, charset, elementType, header, CsvRowTypeResolver.none(), CsvListOptions.DEFAULT);
    }

    public <T> Iterable<T> readValues(InputStream in, Charset charset,
                                      Argument<T> elementType, CsvHeader header,
                                      CsvListOptions options) {
        return readValues(in, charset, elementType, header, CsvRowTypeResolver.none(), options);
    }

    public <T> Iterable<T> readValues(InputStream in, Charset charset,
                                      Argument<T> elementType, CsvHeader header,
                                      CsvRowTypeResolver<T> resolver) {
        return readValues(in, charset, elementType, header, resolver, CsvListOptions.DEFAULT);
    }

    private <T> Iterable<T> readValues(InputStream in, Charset charset,
                                       Argument<T> elementType, CsvHeader header,
                                       CsvRowTypeResolver<T> resolver, CsvListOptions options) {
        CsvFormatConfig format = CsvIntrospection.formatFor(elementType);
        CsvFormat.Shape shape = format.shape();
        if (shape == CsvFormat.Shape.INFER) {
            shape = CsvFormat.Shape.MULTI;
        }
        final CsvFormat.Shape resolvedShape = shape;
        final boolean subtypeRouting = findSubtypeRouting(elementType);
        // Create decoder lazily per iterator to support multiple iterations on re-readable sources
        return () -> {
            CsvStreamDecoder decoder = (CsvStreamDecoder) newDecoder(in, charset);
            return new CsvRowIterator<>(decoder, elementType, resolvedShape, header, subtypeRouting, resolver, options);
        };
    }

    public <T> Iterable<T> readValues(Reader reader, Argument<T> elementType) throws IOException {
        return readValuesLegacy(reader, elementType);
    }

    public <T> Iterable<T> readValues(Reader reader, Argument<T> elementType, CsvHeader header) {
        return readValues(reader, elementType, header, CsvRowTypeResolver.none(), CsvListOptions.DEFAULT);
    }

    public <T> Iterable<T> readValues(Reader reader, Argument<T> elementType, CsvHeader header,
                                      CsvListOptions options) {
        return readValues(reader, elementType, header, CsvRowTypeResolver.none(), options);
    }

    public <T> Iterable<T> readValues(Reader reader, Argument<T> elementType, CsvHeader header,
                                      CsvRowTypeResolver<T> resolver) {
        return readValues(reader, elementType, header, resolver, CsvListOptions.DEFAULT);
    }

    private <T> Iterable<T> readValues(Reader reader, Argument<T> elementType, CsvHeader header,
                                       CsvRowTypeResolver<T> resolver, CsvListOptions options) {
        CsvFormatConfig format = CsvIntrospection.formatFor(elementType);
        CsvFormat.Shape shape = format.shape();
        if (shape == CsvFormat.Shape.INFER) {
            shape = CsvFormat.Shape.MULTI;
        }
        final CsvFormat.Shape resolvedShape = shape;
        final boolean subtypeRouting = findSubtypeRouting(elementType);
        // Create decoder lazily per iterator. For Reader this is a one-shot;
        // caller must provide fresh reader per iteration.
        return () -> {
            CsvStreamDecoder decoder = (CsvStreamDecoder) newDecoder(reader);
            return new CsvRowIterator<>(decoder, elementType, resolvedShape, header, subtypeRouting, resolver, options);
        };
    }

    private <T> Iterable<T> readValuesLegacy(Reader reader, Argument<T> elementType) throws IOException {
        CsvFormatConfig format = CsvIntrospection.formatFor(elementType.getType());
        CsvFormat.Shape shape = format.shape();
        if (shape == CsvFormat.Shape.INFER) {
            shape = CsvFormat.Shape.MULTI;
        }
        final CsvFormat.Shape resolvedShape = shape;
        // Create decoder lazily per iterator. For Reader this is a one-shot;
        // caller must provide fresh reader per iteration.
        return () -> {
            CsvStreamDecoder decoder = (CsvStreamDecoder) newDecoder(reader);
            return new CsvRowIterator<>(decoder, elementType, resolvedShape, null, false, CsvRowTypeResolver.none(), CsvListOptions.DEFAULT);
        };
    }

    // Convenience methods mirroring the legacy CsvMapper API for test compatibility
    public <T> Iterable<T> readAll(String value, Class<T> type) {
        CsvFormatConfig format = CsvIntrospection.formatFor(type);
        CsvFormat.Shape shape = format.shape() == CsvFormat.Shape.INFER ? CsvFormat.Shape.MULTI : format.shape();
        return new LazyCsvList<>(value.getBytes(DEFAULT_CHARSET), Argument.of(type), shape);
    }

    public <T> Iterable<T> readAll(String value, Class<T> type, CsvHeader header) throws IOException {
        return readValues(new ByteArrayInputStream(value.getBytes(DEFAULT_CHARSET)), DEFAULT_CHARSET, Argument.of(type), header);
    }

    public <T> Iterable<T> readAll(String value, Class<T> type, CsvHeader header, CsvListOptions options) throws IOException {
        return readValues(new ByteArrayInputStream(value.getBytes(DEFAULT_CHARSET)), DEFAULT_CHARSET, Argument.of(type), header, options);
    }

    public <T> Iterable<T> read(InputStream input, Charset charset, Class<T> type) throws IOException {
        return readValues(input, charset, Argument.of(type));
    }

    public <T> Iterable<T> read(InputStream input, String charsetName, Class<T> type) throws IOException {
        return read(input, Charset.forName(charsetName), type);
    }

    // Reader-based streaming methods for true streaming without InputStream charset overhead
    public <T> Iterable<T> read(Reader reader, Class<T> type) throws IOException {
        return readValues(reader, Argument.of(type));
    }

    // Helper for subtype routing (used by CsvRowIterator)
    private boolean findSubtypeRouting(Argument<?> elementType) {
        Class<?> rawType = elementType.getType();
        // Argument.of(Class) carries empty annotation metadata; @JsonTypeInfo/@JsonSubTypes are
        // converted to SerdeConfig.SerSubtyped on the generated BeanIntrospection, so read it
        // there rather than from the Argument's own (empty) metadata.
        BeanIntrospection<?> introspection = BeanIntrospector.SHARED.findIntrospection(rawType).orElse(null);
        SubtypeInfo info = introspection != null ? SubtypeInfo.createForType(introspection.getAnnotationMetadata()) : null;
        if (info != null) {
            return true;
        }
        Collection<BeanIntrospection<?>> subtypes;
        try {
            @SuppressWarnings("unchecked")
            var s = (Collection<BeanIntrospection<?>>) registry.getDeserializableSubtypes(rawType);
            subtypes = s;
        } catch (Exception e) {
            return false;
        }
        return !subtypes.isEmpty();
    }

    public <T> @Nullable T read(List<String> value, Class<T> type) throws IOException {
        CsvFormatConfig format = CsvIntrospection.formatFor(type);
        Map<String, @Nullable String> row = CsvRecordMappings.rowToPropertyMap(format, value);
        Decoder rowDecoder = CsvDecoder.forRow(row, format.nullOnEmpty(), this::decodeCsvLine);
        return deserializeRow(rowDecoder, Argument.of(type));
    }

    public <T> Iterable<T> read(Iterable<List<String>> rows, Class<T> type) throws IOException {
        return () -> new Iterator<>() {
            private final Iterator<List<String>> delegate = rows.iterator();

            @Override
            public boolean hasNext() {
                return delegate.hasNext();
            }

            @Override
            public T next() {
                try {
                    T result = read(delegate.next(), type);
                    if (result == null) {
                        throw new NoSuchElementException();
                    }
                    return result;
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
    }

    public String writeToString(Iterable<?> values) throws IOException {
        ByteArrayOutputStream baos = buffer();
        writeValues(baos, values);
        return baos.toString(DEFAULT_CHARSET);
    }

    @SuppressWarnings("NullAway")
    public String writeToString(Iterable<?> values, Collection<String> header) throws IOException {
        ByteArrayOutputStream baos = buffer();
        writeValuesWithHeader(baos, values, null, header, DEFAULT_CHARSET);
        return baos.toString(DEFAULT_CHARSET);
    }

    /**
     * Writes a single value as CSV to the given {@link Writer} without buffering the entire
     * output in memory.
     *
     * @param writer  The writer to write to
     * @param value   The value to write
     * @throws IOException If an I/O error occurs
     */
    public void writeValue(Writer writer, Object value) throws IOException {
        writeValue(writer, value, null);
    }

    /**
     * Writes a single value as CSV to the given {@link Writer} without buffering the entire
     * output in memory.
     *
     * @param writer  The writer to write to
     * @param value   The value to write
     * @param header  Optional header columns; if provided, a header row is written first
     * @throws IOException If an I/O error occurs
     */
    public void writeValue(Writer writer, Object value, @Nullable Collection<String> header) throws IOException {
        writeValuesWithHeader(writer, List.of(value), Argument.of(value.getClass()), header);
    }

    private void writeValuesLegacy(Writer writer,
                                   Iterable<?> values,
                                   Argument<?> elementType,
                                   @Nullable Collection<String> header) throws IOException {
        CsvFormatConfig format = CsvIntrospection.formatFor(elementType);
        try (Encoder encoder = newEncoder(writer)) {
            if (encoder instanceof CsvEncoder csvEncoder) {
                csvEncoder.setLineEncoder(this::encodeCsvLine);
                csvEncoder.configure(format);
                // Configure column projection when explicit header provided
                if (header != null && !header.isEmpty()) {
                    List<String> cols = new ArrayList<>(header);
                    List<String> propNames = cols;
                    if (!format.propertyNames().isEmpty() && format.propertyNames().size() == cols.size()) {
                        propNames = format.propertyNames();
                    }
                    CsvColumnLayout layout = CsvColumnLayout.of(cols, propNames, CsvUnknownColumnPolicy.IGNORE);
                    csvEncoder.configureColumns(layout);
                    csvEncoder.writeHeader(cols);
                } else if (format.writeHeader()) {
                    List<String> headerCols = !format.columns().isEmpty()
                        ? format.columns()
                        : format.propertyNames();
                    if (!headerCols.isEmpty()) {
                        csvEncoder.writeHeader(headerCols);
                    }
                }
            }
            // Hoist EncoderContext and serializer creation out of the per-row loop
            try (Serializer.EncoderContext context = registry.newEncoderContext(JsonViewUtil.extractView(serdeConfiguration, elementType, view))) {
                // Cache last serializer for homogeneous iterables (single-slot cache)
                Serializer<Object> cachedSerializer = null;
                Class<?> cachedType = null;
                Argument<Object> cachedArgument = null;

                for (Object value : values) {
                    requireWritable(value);
                    Class<?> valueType = value.getClass();
                    if (valueType == cachedType && cachedSerializer != null && cachedArgument != null) {
                        cachedSerializer.serialize(encoder, context, cachedArgument, value);
                    } else {
                        Argument<Object> valueArg = (Argument<Object>) Argument.of(valueType);
                        Serializer<Object> serializer = resolveSerializer(encoder, valueType, valueArg, context);
                        cachedSerializer = serializer;
                        cachedType = valueType;
                        cachedArgument = valueArg;
                        serializer.serialize(encoder, context, valueArg, value);
                    }
                }
            }
        }
    }

    public List<@Nullable String> writeAsLine(@Nullable Object value) throws IOException {
        if (value == null) {
            return List.of();
        }
        CsvFormatConfig format = CsvIntrospection.formatFor(value.getClass());
        try (Encoder encoder = newEncoder(new ByteArrayOutputStream(), DEFAULT_CHARSET)) {
            if (encoder instanceof CsvEncoder csvEncoder) {
                csvEncoder.setLineEncoder(this::encodeCsvLine);
                csvEncoder.configure(format);
            }
            serializeRuntimeTyped(encoder, value);
            return encoder instanceof CsvEncoder csvEncoder ? csvEncoder.lastRow() : List.of();
        }
    }

    @Override
    public byte[] writeValueAsBytes(@Nullable Object object) throws IOException {
        ByteArrayOutputStream output = buffer();
        writeValue(output, object);
        return output.toByteArray();
    }

    @Override
    public <T> byte[] writeValueAsBytes(Argument<T> type, @Nullable T object) throws IOException {
        ByteArrayOutputStream output = buffer();
        writeValue(output, type, object);
        return output.toByteArray();
    }

    /**
     * Returns a reusable {@link ByteArrayOutputStream} for {@link #writeValueAsBytes}.
     * Reusing the buffer across calls avoids allocating a fresh {@code ByteArrayOutputStream}
     * and its backing array on every call, which matters on the serialization hot path.
     */
    private ByteArrayOutputStream buffer() {
        ByteArrayOutputStream output = BUFFER.get();
        output.reset();
        return output;
    }

    @Override
    public void updateValueFromTree(Object value, JsonNode tree) {
        throw new UnsupportedOperationException("CSV does not support updating from a JSON tree");
    }

    @Override
    public <T> T updateValue(T valueToUpdate, Argument<T> type, InputStream inputStream) throws IOException {
        throw new UnsupportedOperationException("CSV does not support updating existing values");
    }

    @Override
    public <T> T updateValue(T valueToUpdate, Argument<T> type, byte[] byteArray) throws IOException {
        throw new UnsupportedOperationException("CSV does not support updating existing values");
    }

    @Override
    public io.micronaut.json.JsonStreamConfig getStreamConfig() {
        return io.micronaut.json.JsonStreamConfig.DEFAULT;
    }

    private <T> void serialize(Encoder encoder, T object, Argument<T> type) throws IOException {
        try (Serializer.EncoderContext context = registry.newEncoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view))) {
            Serializer<? super T> serializer;
            if (encoder instanceof CsvEncoder && NEEDS_CSV_BEAN_SERDE.get(type.getType())) {
                // The registry serde does not understand CSV column semantics (renames, order,
                // ignores or inline cells), so use the CSV-aware runtime serde for this format.
                serializer = csvBeanSerializers.get(type.getType());
            } else {
                serializer = context.findSerializer(type).createSpecific(context, type);
            }
            serializer.serialize(encoder, context, type, object);
        }
    }

    @SuppressWarnings("unchecked")
    private void serializeRuntimeTyped(Encoder encoder, Object object) throws IOException {
        serialize(encoder, object, (Argument<Object>) Argument.of(object.getClass()));
    }

    @SuppressWarnings("unchecked")
    private <T> @Nullable T deserializeRow(Decoder decoder, Argument<T> type) throws IOException {
        if (isRawMap(type)) {
            if (decoder instanceof CsvDecoder csvDecoder) {
                return (T) new LinkedHashMap<>(csvDecoder.row());
            }
            if (decoder instanceof CsvStreamDecoder csvStreamDecoder) {
                Decoder rowDecoder = csvStreamDecoder.decodeObject(type);
                if (rowDecoder instanceof CsvDecoder csvDecoder) {
                    return (T) new LinkedHashMap<>(csvDecoder.row());
                }
            }
        }
        try (Deserializer.DecoderContext context = registry.newDecoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view))) {
            Deserializer<? extends T> deserializer = createDeserializer(context, type);
            return deserializer.deserializeNullable(decoder, context, type);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> @Nullable T deserializeRow(Decoder decoder, Argument<T> type,
                                           Deserializer.DecoderContext context,
                                           Deserializer<? extends T> deserializer) throws IOException {
        if (isRawMap(type)) {
            if (decoder instanceof CsvDecoder csvDecoder) {
                return (T) new LinkedHashMap<>(csvDecoder.row());
            }
            if (decoder instanceof CsvStreamDecoder csvStreamDecoder) {
                Decoder rowDecoder = csvStreamDecoder.decodeObject(type);
                if (rowDecoder instanceof CsvDecoder csvDecoder) {
                    return (T) new LinkedHashMap<>(csvDecoder.row());
                }
            }
        }
        return deserializer.deserializeNullable(decoder, context, type);
    }

    @SuppressWarnings("unchecked")
    private <T> Deserializer<? extends T> createDeserializer(Deserializer.DecoderContext context, Argument<T> type) throws IOException {
        if (NEEDS_CSV_BEAN_SERDE.get(type.getType())) {
            return (Deserializer<? extends T>) new CsvBeanDeserializer(type.getType(), this::decodeCsvLine, context);
        }
        return context.findDeserializer(type).createSpecific(context, type);
    }

    static boolean needsCsvBeanSerde(Class<?> type) {
        return NEEDS_CSV_BEAN_SERDE.get(type);
    }

    private static boolean resolveNeedsCsvBeanSerde(Class<?> type) {
        BeanIntrospection<?> introspection = BeanIntrospector.SHARED.findIntrospection(type).orElse(null);
        if (introspection == null) {
            return false;
        }
        AnnotationMetadata typeMetadata = introspection.getAnnotationMetadata();
        if (typeMetadata.hasAnnotation(CsvFormat.class)) {
            return true;
        }
        for (BeanProperty<?, ?> property : introspection.getBeanProperties()) {
            AnnotationMetadata propertyMetadata = property.getAnnotationMetadata();
            if (propertyMetadata.hasAnnotation(CsvFormat.class) || propertyMetadata.hasAnnotation(CsvProperty.class)) {
                return true;
            }
        }
        // A serialized name that differs from the bean property name (for example @JsonProperty)
        // is resolved by the CSV backends into property keys, so the registry serde would not
        // find its own serialized keys. Keep using the CSV-aware serde in that case.
        CsvFormatConfig format = CsvIntrospection.formatFor(type);
        return !format.columns().equals(format.propertyNames());
    }

    private static boolean isRawMap(Argument<?> type) {
        Class<?> clazz = type.getType();
        // Only treat raw/untyped Map, HashMap, LinkedHashMap as raw maps.
        // Typed maps (Map<String, Integer>, TreeMap, etc.) should go through
        // the registry for proper type conversion.
        return type.getTypeVariables().isEmpty()
            && (clazz == Map.class
                || clazz == HashMap.class
                || clazz == LinkedHashMap.class);
    }

    private final class LazyCsvList<T> extends AbstractList<T> {
        private final byte[] bytes;
        private final Argument<T> type;
        private final CsvFormat.Shape shape;
        private final List<T> cache = new ArrayList<>();
        @Nullable
        private CsvStreamDecoder decoder;
        private boolean exhausted;

        LazyCsvList(byte[] bytes, Argument<T> type, CsvFormat.Shape shape) {
            this.bytes = bytes;
            this.type = type;
            this.shape = shape;
        }

        private void fill(int index) throws IOException {
            if (decoder == null) {
                decoder = (CsvStreamDecoder) newDecoder(new ByteArrayInputStream(bytes), DEFAULT_CHARSET);
            }
            while (!exhausted && cache.size() <= index) {
                // FIRST ends the list after the first record without decoding the next one,
                // mirroring CsvRowIterator.
                if (shape == CsvFormat.Shape.FIRST && !cache.isEmpty()) {
                    exhausted = true;
                    decoder.close();
                    break;
                }
                if (decoder.hasNextRow(type)) {
                    // SINGLE rejects a second record before it is added to the cache.
                    if (shape == CsvFormat.Shape.SINGLE && !cache.isEmpty()) {
                        exhausted = true;
                        decoder.close();
                        throw new CsvShapeException(CsvFormat.Shape.SINGLE, cache.size() + 1);
                    }
                    cache.add(deserializeRow(decoder, type));
                } else {
                    exhausted = true;
                    decoder.close();
                }
            }
        }

        @Override
        public T get(int index) {
            try {
                fill(index);
                return cache.get(index);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public int size() {
            try {
                fill(Integer.MAX_VALUE);
                return cache.size();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public Iterator<T> iterator() {
            // Return a streaming iterator that doesn't cache - each iteration re-parses from bytes
            // This is truly lazy and doesn't buffer all items in memory
            return new Iterator<>() {
                @Nullable
                private CsvStreamDecoder iterDecoder;
                private boolean iterPrepared;
                private boolean iterAvailable;
                private int iterCount;

                private void ensureDecoder() {
                    if (iterDecoder == null) {
                        iterDecoder = (CsvStreamDecoder) newDecoder(new ByteArrayInputStream(bytes), DEFAULT_CHARSET);
                    }
                }

                @Override
                public boolean hasNext() {
                    if (shape == CsvFormat.Shape.FIRST && iterCount >= 1) {
                        // FIRST ends iteration after the first record, mirroring CsvRowIterator.
                        if (iterDecoder != null) {
                            try {
                                iterDecoder.close();
                            } catch (IOException ignored) {
                                // Ignore close failures on exhaustion
                            }
                            iterDecoder = null;
                        }
                        iterAvailable = false;
                        iterPrepared = true;
                        return false;
                    }
                    if (!iterPrepared) {
                        try {
                            ensureDecoder();
                            if (iterDecoder == null) {
                                iterAvailable = false;
                            } else {
                                iterAvailable = iterDecoder.hasNextRow(type);
                                if (!iterAvailable) {
                                    iterDecoder.close();
                                }
                            }
                            iterPrepared = true;
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                    return iterAvailable;
                }

                @Override
                public T next() {
                    if (!hasNext()) {
                        throw new NoSuchElementException();
                    }
                    iterPrepared = false;
                    try {
                        ensureDecoder();
                        if (iterDecoder == null) {
                            throw new NoSuchElementException();
                        }
                        // SINGLE rejects a second record before decoding it, mirroring CsvRowIterator.
                        if (shape == CsvFormat.Shape.SINGLE && iterCount >= 1) {
                            iterDecoder.close();
                            throw new CsvShapeException(CsvFormat.Shape.SINGLE, iterCount + 1);
                        }
                        T result = deserializeRow(iterDecoder, type);
                        if (result == null) {
                            throw new NoSuchElementException();
                        }
                        iterCount++;
                        return result;
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            };
        }
    }

    private final class CsvRowIterator<T> implements Iterator<T> {
        private final CsvStreamDecoder decoder;
        private final Argument<T> type;
        private final CsvFormat.Shape shape;
        @Nullable
        private final CsvHeader header;
        private final boolean hasSubtypeRouting;
        private final CsvRowTypeResolver<T> resolver;
        private final CsvUnknownColumnPolicy unknownColumnPolicy;
        private Deserializer.@Nullable DecoderContext context;
        @Nullable
        private Deserializer<? extends T> deserializer;
        private int count = 0;
        private boolean prepared;
        private boolean available;
        private boolean closed;
        private boolean headerValidated;
        @Nullable
        private List<String> fileColumns;

        CsvRowIterator(CsvStreamDecoder decoder,
                       Argument<T> type,
                       CsvFormat.Shape shape,
                       @Nullable CsvHeader header,
                       boolean hasSubtypeRouting,
                       CsvRowTypeResolver<T> resolver,
                       CsvListOptions options) {
            this.decoder = decoder;
            this.type = type;
            this.shape = shape;
            this.header = header;
            this.hasSubtypeRouting = hasSubtypeRouting;
            this.resolver = resolver;
            CsvUnknownColumnPolicy policy = options.unknownColumns();
            this.unknownColumnPolicy = policy == null ? CsvUnknownColumnPolicy.IGNORE : policy;
        }

        private void ensureContext() throws IOException {
            if (context == null) {
                // Hoist DecoderContext and deserializer creation out of the per-row loop
                context = registry.newDecoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view));
                if (!hasSubtypeRouting && Objects.equals(resolver, CsvRowTypeResolver.none())) {
                    deserializer = createDeserializer(context, type);
                }
            }
        }

        @Override
        public boolean hasNext() {
            if (closed) {
                return false;
            }
            if (shape == CsvFormat.Shape.FIRST && count >= 1) {
                // FIRST ends iteration after the first record without decoding the next one.
                close();
                return false;
            }
            if (!prepared) {
                try {
                    ensureContext();
                    // Use the element type for hasNextRow so the declared dialect (delimiter,
                    // header mode, etc.) is preserved for polymorphic reads. The decoders
                    // accept all columns via headerColumns() regardless of the type passed.
                    available = decoder.hasNextRow(type);
                    validateHeaderOnce();
                    prepared = true;
                    if (!available) {
                        close();
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return available;
        }

        /**
         * Validates header constraints once against the parsed file header.
         * - For STRICT mode: rejects unknown file columns not in the requested header.
         * - For requested header (any mode): validates all requested columns exist in file header.
         * This is done once, not per row.
         */
        private void validateHeaderOnce() throws IOException {
            if (headerValidated || header == null) {
                return;
            }
            headerValidated = true;
            fileColumns = decoder.headerColumns();

            // If there's no file header (headerless input), we can't validate file columns.
            // Missing requested columns will be handled as null during row projection.
            if (fileColumns.isEmpty()) {
                return;
            }

            // STRICT: reject file columns not present in requested header
            if (unknownColumnPolicy == CsvUnknownColumnPolicy.STRICT) {
                List<String> unknown = fileColumns.stream()
                    .filter(column -> !header.columns().contains(column))
                    .toList();
                if (!unknown.isEmpty()) {
                    close();
                    throw new CsvException("Unknown file column(s) not present in requested header: " + unknown);
                }
            }

            // Validate that all requested header columns are present in the file header.
            // Missing requested columns will be decoded as null for each row.
            List<String> missing = header.columns().stream()
                .filter(col -> !fileColumns.contains(col))
                .toList();
            if (!missing.isEmpty()) {
                close();
                throw new CsvException("Requested header column(s) not found in file header: " + missing);
            }
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            prepared = false;
            try {
                ensureContext();
                if (context == null) {
                    throw new NoSuchElementException();
                }
                T result;
                if (hasSubtypeRouting || !Objects.equals(resolver, CsvRowTypeResolver.none())) {
                    // Heterogeneous list path: decode row as map, resolve subtype, then deserialize.
                    // Use the element type so the declared dialect is preserved.
                    CsvDecoder rowDecoder = decodeRowAsMap(type);
                    Map<String, @Nullable String> rawRow = rowDecoder.row();
                    Class<? extends T> runtimeType = resolveRuntimeType(rowDecoder);
                    if (runtimeType != null) {
                        Argument<? extends T> subtypeArg = Argument.of((Class<? extends T>) runtimeType);
                        @SuppressWarnings("unchecked")
                        Deserializer<? extends T> subtypeDeser = (Deserializer<? extends T>) new CsvBeanDeserializer(runtimeType, CsvObjectMapper.this::decodeCsvLine, context);
                        // Project row onto requested header columns, supplying null for missing trailing cells
                        CsvFormatConfig subtypeFormat = CsvIntrospection.formatFor(runtimeType);
                        Map<String, @Nullable String> projectedRow = projectRow(rawRow, subtypeFormat);
                        Map<String, @Nullable String> propRow = normalizeRow(subtypeFormat, projectedRow);
                        CsvDecoder propDecoder = CsvDecoder.forRow(propRow, subtypeFormat.nullOnEmpty(), CsvObjectMapper.this::decodeCsvLine);
                        result = (T) subtypeDeser.deserializeNullable(propDecoder, context, (Argument) subtypeArg);
                    } else if (deserializer != null) {
                        // Project row onto requested header columns
                        CsvFormatConfig format = CsvIntrospection.formatFor(type);
                        Map<String, @Nullable String> projectedRow = projectRow(rawRow, format);
                        Map<String, @Nullable String> propRow = normalizeRow(format, projectedRow);
                        CsvDecoder propDecoder = CsvDecoder.forRow(propRow, format.nullOnEmpty(), CsvObjectMapper.this::decodeCsvLine);
                        result = deserializeRow(propDecoder, type, context, deserializer);
                    } else {
                        if (hasSubtypeRouting) {
                            throw new CsvException("Cannot resolve runtime type for row: discriminator column is missing from the file header or row");
                        }
                        throw new NoSuchElementException();
                    }
                } else if (deserializer != null) {
                    // Homogeneous path: decode row as map, project onto requested header columns
                    CsvDecoder rowDecoder = decodeRowAsMap(type);
                    Map<String, @Nullable String> rawRow = rowDecoder.row();
                    CsvFormatConfig format = CsvIntrospection.formatFor(type);
                    Map<String, @Nullable String> projectedRow = projectRow(rawRow, format);
                    Map<String, @Nullable String> propRow = normalizeRow(format, projectedRow);
                    CsvDecoder propDecoder = CsvDecoder.forRow(propRow, format.nullOnEmpty(), CsvObjectMapper.this::decodeCsvLine);
                    result = deserializeRow(propDecoder, type, context, deserializer);
                } else {
                    throw new NoSuchElementException();
                }
                if (result == null) {
                    throw new NoSuchElementException();
                }
                count++;
                // Enforce shape: SINGLE rejects a second record. FIRST simply ends iteration
                // after the first record (handled in hasNext), so it never reaches here.
                if (shape == CsvFormat.Shape.SINGLE && count > 1) {
                    close();
                    throw new CsvShapeException(CsvFormat.Shape.SINGLE, count);
                }
                return result;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /**
         * Projects the raw row (keyed by bean property names) onto the requested header columns.
         * Header columns (file column names) are translated to property names using the format's
         * column mapping before lookup, so renamed columns (@CsvProperty(name=...)) resolve
         * correctly. Missing columns become null. Extra columns are dropped.
         */
        private Map<String, @Nullable String> projectRow(Map<String, @Nullable String> rawRow,
                                                          CsvFormatConfig format) {
            if (header == null) {
                return rawRow;
            }
            List<String> columns = format.columns();
            List<String> propertyNames = format.propertyNames();
            Map<String, @Nullable String> projected = new LinkedHashMap<>(header.columns().size());
            for (String col : header.columns()) {
                int idx = columns.indexOf(col);
                String propName = (idx >= 0 && idx < propertyNames.size()) ? propertyNames.get(idx) : col;
                projected.put(propName, rawRow.get(propName));
            }
            return projected;
        }

        /**
         * Normalizes cell values (trimming, null-value conversion) for a property-name-keyed row.
         * Replaces {@link CsvRecordMappings#toPropertyMap} after projection, since the keys are
         * already property names and no further renaming is needed.
         */
        private static Map<String, @Nullable String> normalizeRow(CsvFormatConfig config,
                                                                   Map<String, @Nullable String> values) {
            Map<String, @Nullable String> result = new LinkedHashMap<>(values.size());
            for (Map.Entry<String, @Nullable String> entry : values.entrySet()) {
                String v = entry.getValue();
                if (v == null) {
                    result.put(entry.getKey(), null);
                    continue;
                }
                String normalized = config.trim() ? v.trim() : v;
                result.put(entry.getKey(), normalized.equals(config.nullValue()) ? null : normalized);
            }
            return result;
        }

        private CsvDecoder decodeRowAsMap(Argument<?> arg) throws IOException {
            Decoder rowDecoder = decoder.decodeObject(arg);
            if (!(rowDecoder instanceof CsvDecoder csvDecoder)) {
                throw new CsvException("Expected CsvDecoder for row decoding");
            }
            return csvDecoder;
        }

        private @Nullable Class<? extends T> resolveRuntimeType(CsvDecoder rowDecoder) throws IOException {
            Map<String, @Nullable String> row = rowDecoder.row();
            if (!Objects.equals(resolver, CsvRowTypeResolver.none())) {
                Class<? extends T> resolved = resolver.resolve(row, type);
                if (resolved != null) {
                    return resolved;
                }
            }
            if (hasSubtypeRouting) {
                // Argument.of(Class) carries empty annotation metadata; resolve it via the
                // BeanIntrospection so @JsonTypeInfo/@JsonSubTypes converted to SerSubtyped
                // are visible, mirroring DeserBean/SerBean behaviour.
                BeanIntrospection<? extends T> parentIntrospection = BeanIntrospector.SHARED
                    .findIntrospection(type.getType()).orElse(null);
                if (parentIntrospection != null) {
                    SubtypeInfo info = SubtypeInfo.createForType(parentIntrospection.getAnnotationMetadata());
                    if (info != null) {
                        String discriminatorValue = row.get(info.discriminatorName());
                        if (discriminatorValue != null) {
                            for (Map.Entry<Class<?>, String[]> entry : info.subtypes().entrySet()) {
                                for (String name : entry.getValue()) {
                                    if (name.equals(discriminatorValue)) {
                                        return (Class<? extends T>) entry.getKey();
                                    }
                                }
                            }
                            if (info.defaultImpl() != null) {
                                return (Class<? extends T>) info.defaultImpl();
                            }
                            throw new CsvException("Unknown discriminator value '" + discriminatorValue +
                                "' for type " + type.getType().getName() +
                                ". Expected one of: " + info.subtypes().values().stream().flatMap(Arrays::stream).toList());
                        }
                    }
                }
                // Fall back to registry deserializable subtypes, matching the discriminator
                // value against each subtype's SerdeConfig.TYPE_NAME / TYPE_NAMES.
                try {
                    Collection<BeanIntrospection<? extends T>> subtypes = registry.getDeserializableSubtypes(type.getType());
                    if (!subtypes.isEmpty()) {
                        // Determine discriminator column: prefer SubtypeInfo name; otherwise
                        // the first CSV column of the first subtype.
                        String discriminatorColumn = null;
                        if (parentIntrospection != null) {
                            SubtypeInfo info = SubtypeInfo.createForType(parentIntrospection.getAnnotationMetadata());
                            if (info != null) {
                                discriminatorColumn = info.discriminatorName();
                            }
                        }
                        if (discriminatorColumn == null) {
                            for (BeanIntrospection<? extends T> subtype : subtypes) {
                                CsvFormatConfig subFormat = CsvIntrospection.formatFor(subtype.getBeanType());
                                if (!subFormat.columns().isEmpty()) {
                                    discriminatorColumn = subFormat.columns().getFirst();
                                    break;
                                }
                            }
                        }
                        if (discriminatorColumn != null) {
                            String discriminatorValue = row.get(discriminatorColumn);
                            if (discriminatorValue != null) {
                                for (BeanIntrospection<? extends T> subtype : subtypes) {
                                    String typeName = subtype.stringValue(SerdeConfig.class, SerdeConfig.TYPE_NAME).orElse(null);
                                    if (typeName != null && typeName.equals(discriminatorValue)) {
                                        return subtype.getBeanType();
                                    }
                                    for (String name : subtype.stringValues(SerdeConfig.class, SerdeConfig.TYPE_NAMES)) {
                                        if (name.equals(discriminatorValue)) {
                                            return subtype.getBeanType();
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            return null;
        }

        private void close() {
            if (!closed) {
                closed = true;
                if (context != null) {
                    try {
                        context.close();
                    } catch (IOException ignored) {
                        // Ignore close exceptions during cleanup
                    }
                }
                try {
                    decoder.close();
                } catch (IOException ignored) {
                    // Ignore close exceptions during cleanup
                }
            }
        }
    }

    @FunctionalInterface
    private interface EncoderSupplier {
        Encoder get() throws IOException;
    }
}
