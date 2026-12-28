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
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.type.Argument;
import io.micronaut.json.JsonStreamConfig;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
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
     * The CSV object mapper bean qualifier.
     */
    public static final String CSV_MAPPER_NAME = "csv";

    /**
     * The default charset used when reading or writing CSV without an explicit charset.
     */
    public static final Charset DEFAULT_CHARSET = StandardCharsets.UTF_8;

    /**
     * A per-thread stack of reusable {@link ByteArrayOutputStream} buffers. A stack (rather than
     * a single buffer) is required so that nested encodes - for example a custom serializer that
     * calls {@link #writeValueAsBytes} while an outer encode is in progress - each get their own
     * buffer instead of clobbering the active outer buffer.
     */
    private static final ThreadLocal<Deque<ByteArrayOutputStream>> BUFFER_STACK =
        ThreadLocal.withInitial(ArrayDeque::new);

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

    protected abstract CsvEncoder newEncoder(OutputStream outputStream, Charset charset);

    protected abstract CsvEncoder newEncoder(Writer writer);

    protected abstract CsvStreamDecoder newDecoder(InputStream inputStream, Charset charset);

    protected abstract CsvStreamDecoder newDecoder(Reader reader);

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
        // A tree has no cells: it is written by the serializers of the registry, so it is read by
        // the matching deserializers instead of the CSV-aware ones.
        try (Deserializer.DecoderContext context = registry.newDecoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view))) {
            return context.findDeserializer(type).createSpecific(context, type).deserializeNullable(decoder, context, type);
        }
    }

    @Override
    public <T> @Nullable T readValue(InputStream inputStream, Argument<T> type) throws IOException {
        return readValue(inputStream, DEFAULT_CHARSET, type);
    }

    public <T> @Nullable T readValue(InputStream inputStream, Charset charset, Argument<T> type) throws IOException {
        if (isRecordCollection(type.getType()) && type.getFirstTypeVariable().isPresent()) {
            return readCollection(inputStream, charset, type, type.getFirstTypeVariable().get());
        }
        CsvFormat.Shape shape = CsvIntrospection.recordFormatFor(type).shape();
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
        if (isPolymorphic(type)) {
            return readPolymorphicValue(newDecoder(inputStream, charset), type, shape);
        }
        try (CsvStreamDecoder decoder = newDecoder(inputStream, charset)) {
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

    /**
     * Checks whether every element of a type is a record. An introspected bean that is also
     * iterable is a record itself.
     */
    private static boolean isRecordCollection(Class<?> type) {
        return Iterable.class.isAssignableFrom(type)
            && BeanIntrospector.SHARED.findIntrospection(type).isEmpty();
    }

    private <T> T readCollection(InputStream inputStream,
                                 Charset charset,
                                 Argument<T> type,
                                 Argument<?> elementType) throws IOException {
        List<Object> records = new ArrayList<>();
        try {
            readValues(inputStream, charset, elementType).forEach(records::add);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        if (type.getType().isInstance(records)) {
            return type.getType().cast(records);
        }
        try (Deserializer.DecoderContext context = registry.newDecoderContext(view)) {
            return context.getConversionService().convert(records, type.getType())
                .orElseThrow(() -> new CsvException("Cannot read CSV records into a " + type.getType().getName()));
        }
    }

    /**
     * Returns the type of the records of a collection. It is taken from the elements if the
     * declared type does not include it.
     */
    @SuppressWarnings("unchecked")
    private static Argument<Object> recordType(Argument<?> type, Iterable<?> records) throws CsvException {
        Argument<?> declared = type.getFirstTypeVariable().orElse(null);
        if (declared != null && declared.getType() != Object.class) {
            return (Argument<Object>) declared;
        }
        Class<?> recordType = null;
        if (records instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item == null || (recordType != null && recordType != item.getClass())) {
                    recordType = null;
                    break;
                }
                recordType = item.getClass();
            }
        }
        if (recordType == null) {
            throw new CsvException("Cannot determine the record type of a " + type.getType().getName()
                + ". Pass an Argument with the element type.");
        }
        return (Argument<Object>) Argument.of(recordType);
    }

    private <T> @Nullable T readPolymorphicValue(CsvStreamDecoder decoder, Argument<T> type, CsvFormat.Shape shape) throws IOException {
        CsvRowIterator<T> rows = new CsvRowIterator<>(
            decoder, type, CsvFormat.Shape.MULTI, null, CsvRowTypeResolver.none(), CsvListOptions.DEFAULT);
        try {
            if (!rows.hasNext()) {
                return null;
            }
            T result = rows.next();
            if (shape == CsvFormat.Shape.SINGLE && rows.hasNext()) {
                throw new CsvShapeException(CsvFormat.Shape.SINGLE, 2);
            }
            return result;
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            rows.close();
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
    @SuppressWarnings("unchecked")
    public void writeValue(OutputStream outputStream, @Nullable Object object) throws IOException {
        if (object == null) {
            return;
        }
        writeValue(outputStream, (Argument<Object>) Argument.of(object.getClass()), object);
    }

    @Override
    public <T> void writeValue(OutputStream outputStream, Argument<T> type, @Nullable T object) throws IOException {
        if (object == null) {
            return;
        }
        writeValue(outputStream, type, object, DEFAULT_CHARSET);
    }

    @Internal
    public <T> void writeValue(OutputStream outputStream, Argument<T> type, @Nullable T object, Charset charset) throws IOException {
        if (object == null) {
            return;
        }
        if (object instanceof Iterable<?> records && isRecordCollection(type.getType())) {
            if (records instanceof Collection<?> collection && collection.isEmpty()
                && type.getFirstTypeVariable().isEmpty()) {
                return;
            }
            writeValues(outputStream, charset, recordType(type, records), records);
            return;
        }
        if (isPolymorphic(type)) {
            // The discriminator and the columns depend on the runtime type of the value
            writeValues(outputStream, charset, type, List.of(object));
            return;
        }
        CsvFormatConfig format = CsvIntrospection.recordFormatFor(type);
        try (CsvEncoder encoder = newEncoder(outputStream, charset)) {
            encoder.setLineEncoder(this::encodeCsvLine);
            encoder.configure(format);
            configureColumns(encoder, type, format, format.columns(), format.writeHeader(), CsvListOptions.DEFAULT);
            serialize(encoder, object, type);
        }
    }

    /**
     * Fixes the columns of the document, so every record has the same cells whether or not the
     * serializer writes all properties, and writes the header row.
     */
    private static void configureColumns(CsvEncoder encoder,
                                         Argument<?> type,
                                         CsvFormatConfig format,
                                         List<String> columns,
                                         boolean writeHeader,
                                         CsvListOptions options) throws IOException {
        if (columns.isEmpty() && !format.explicitColumns()) {
            // Without known columns the cells are appended in the order they are serialized
            return;
        }
        List<String> propertyNames = new ArrayList<>(columns.size());
        for (String column : columns) {
            int index = format.columns().indexOf(column);
            propertyNames.add(index < 0 ? column : format.propertyNames().get(index));
        }
        encoder.configureColumns(CsvColumnLayout.of(
            columns, propertyNames, CsvIntrospection.formatFor(type.getType()), options.unknownColumns()));
        if (writeHeader && !columns.isEmpty()) {
            encoder.writeHeader(columns);
        }
    }

    public <T> void writeValues(OutputStream out, Charset charset,
                                Argument<T> elementType, Iterable<? extends T> values) throws IOException {
        writeValuesWithHeader(out, values, elementType, null, CsvListOptions.DEFAULT, charset);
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
        CsvFormatConfig format = CsvIntrospection.recordFormatFor(elementType);
        SubtypeInfo subtypeInfo = isPolymorphic(elementType) ? subtypeInfo(elementType.getType()) : null;
        try (CsvEncoder encoder = encoderSupplier.get()) {
            encoder.setLineEncoder(this::encodeCsvLine);
            encoder.configure(format);
            boolean writeHeader = (header == null || header.mode() == CsvFormat.Header.INFER)
                ? format.writeHeader()
                : header.writeHeader();
            List<String> columns = header != null ? header.columns() : recordColumns(elementType, format);
            if (subtypeInfo != null && !columns.contains(subtypeInfo.discriminatorName())) {
                throw new CsvException("The columns of the polymorphic type " + elementType.getType().getName()
                    + " do not include the discriminator column '" + subtypeInfo.discriminatorName() + "'");
            }
            configureColumns(encoder, elementType, format, columns, writeHeader, options);
            try (Serializer.EncoderContext context = registry.newEncoderContext(JsonViewUtil.extractView(serdeConfiguration, elementType, view))) {
                Serializer<? super T> declaredSerializer = null;
                if (hasSubtypes(elementType.getType())) {
                    // For polymorphic parents, use the registry serializer (RuntimeTypeSerializer)
                    // which emits the discriminator and delegates to the runtime subtype serializer.
                    // This preserves subtype-only fields while still writing the discriminator column.
                    declaredSerializer = context.findSerializer(elementType).createSpecific(context, elementType);
                }
                // Single-slot per-row serializer cache by runtime value class for non-heterogeneous
                // iterables (matches legacy writeValuesLegacy). Resolving only the declared serializer
                // breaks List<Map> data declared as String, where each row's runtime class differs.
                Map<Class<?>, CsvBeanSerializer> subtypeSerializers = new HashMap<>();
                Serializer<Object> cachedSerializer = null;
                Class<?> cachedType = null;
                Argument<Object> cachedArgument = null;

                for (T value : values) {
                    requireWritable(value);
                    try {
                        encoder.setCurrentRowSubtype(value.getClass());
                        if (declaredSerializer != null && NEEDS_CSV_BEAN_SERDE.get(value.getClass())) {
                            // The registry serializer writes the serialized names, so the CSV mapping
                            // of a subtype needs the CSV-aware serializer and the discriminator.
                            CsvBeanSerializer subtypeSerializer = subtypeSerializers.computeIfAbsent(
                                value.getClass(), subtype -> csvBeanSerializers.get(subtype).forDocument());
                            serializeSubtype(subtypeSerializer, encoder, context, subtypeInfo, value);
                        } else if (declaredSerializer != null) {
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

    private static void serializeSubtype(CsvBeanSerializer serializer,
                                         CsvEncoder encoder,
                                         Serializer.EncoderContext context,
                                         @Nullable SubtypeInfo subtypeInfo,
                                         Object value) throws IOException {
        Class<?> valueType = value.getClass();
        serializer.serialize(
            encoder,
            context,
            Argument.of(valueType),
            value,
            subtypeInfo == null ? null : subtypeInfo.discriminatorName(),
            subtypeInfo == null ? null : discriminatorValue(subtypeInfo, valueType)
        );
    }

    private static @Nullable String discriminatorValue(SubtypeInfo subtypeInfo, Class<?> valueType) {
        String[] names = subtypeInfo.subtypes().get(valueType);
        if (names == null || names.length == 0) {
            names = BeanIntrospector.SHARED.findIntrospection(valueType)
                .map(introspection -> introspection.stringValues(SerdeConfig.class, SerdeConfig.TYPE_NAMES))
                .orElse(null);
        }
        if (names == null || names.length == 0) {
            return null;
        }
        return typeName(valueType, names[0]);
    }

    /**
     * Resolves the names of the subtypes. They include the subtypes the parent does not list, which
     * are identified by their own type name.
     */
    private SubtypeNames resolveSubtypeNames(Class<?> type) {
        Collection<? extends BeanIntrospection<?>> subtypes = registry.getDeserializableSubtypes(type);
        SubtypeInfo info = BeanIntrospector.SHARED.findIntrospection(type)
            .map(introspection -> SubtypeInfo.createForType(introspection.getAnnotationMetadata()))
            .orElse(null);
        Map<String, Class<?>> types = new LinkedHashMap<>();
        if (info != null) {
            info.subtypes().forEach((subtype, names) -> {
                for (String name : names) {
                    types.putIfAbsent(typeName(subtype, name), subtype);
                }
            });
        }
        String firstColumn = null;
        for (BeanIntrospection<?> subtype : subtypes) {
            Class<?> beanType = subtype.getBeanType();
            subtype.stringValue(SerdeConfig.class, SerdeConfig.TYPE_NAME)
                .ifPresent(name -> types.putIfAbsent(typeName(beanType, name), beanType));
            for (String name : subtype.stringValues(SerdeConfig.class, SerdeConfig.TYPE_NAMES)) {
                types.putIfAbsent(typeName(beanType, name), beanType);
            }
            List<String> columns = CsvIntrospection.columnsFor(beanType);
            if (firstColumn == null && !columns.isEmpty()) {
                firstColumn = columns.getFirst();
            }
        }
        return info == null
            ? new SubtypeNames(firstColumn, types, null, false)
            : new SubtypeNames(info.discriminatorName(), types, info.defaultImpl(), true);
    }

    private static String typeName(Class<?> type, String name) {
        return SerdeConfig.TYPE_NAME_CLASS_SIMPLE_NAME_PLACEHOLDER.equals(name) ? type.getSimpleName() : name;
    }

    /**
     * Checks whether the runtime type of the records of the given type is identified by a
     * discriminator column.
     *
     * @param type The declared type of the records
     * @return Whether the type is polymorphic
     * @since 3.3.0
     */
    @Internal
    public final boolean isPolymorphic(Argument<?> type) {
        return subtypeInfo(type.getType()) != null && hasSubtypes(type.getType());
    }

    /**
     * Returns the subtype metadata of a type that writes its discriminator as a property. It is
     * read from the introspection, because an argument created from a class has no annotations.
     */
    private static @Nullable SubtypeInfo subtypeInfo(Class<?> type) {
        BeanIntrospection<?> introspection = BeanIntrospector.SHARED.findIntrospection(type).orElse(null);
        SubtypeInfo info = introspection == null ? null : SubtypeInfo.createForType(introspection.getAnnotationMetadata());
        return info != null && !info.deduct() && info.discriminatorType() == SerdeConfig.SerSubtyped.DiscriminatorType.PROPERTY
            ? info : null;
    }

    /**
     * Returns the columns of the records when the caller does not supply a header. The records of a
     * polymorphic type have the columns of all subtypes, unless the columns are configured.
     */
    private List<String> recordColumns(Argument<?> elementType, CsvFormatConfig format) {
        if (!format.explicitColumns() && isPolymorphic(elementType)) {
            return CsvHeader.forType(elementType, registry).columns();
        }
        return format.columns();
    }

    private boolean hasSubtypes(Class<?> type) {
        try {
            return !registry.getDeserializableSubtypes(type).isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private Serializer<Object> resolveSerializer(Encoder encoder, Class<?> valueType, Argument<Object> valueArg, Serializer.EncoderContext context) throws IOException {
        if (encoder instanceof CsvEncoder && NEEDS_CSV_BEAN_SERDE.get(valueType)) {
            return csvBeanSerializers.get(valueType).forDocument();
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

    public <T> Iterable<T> readValues(InputStream inputStream, Charset charset, Argument<T> elementType) {
        // For an InputStream this is a one-shot; the caller must provide a fresh stream per iteration
        return readValues(() -> newDecoder(inputStream, charset), elementType, null, CsvRowTypeResolver.none(), CsvListOptions.DEFAULT);
    }

    // Header-aware read API
    public <T> Iterable<T> readValues(InputStream in, Charset charset,
                                      Argument<T> elementType, CsvHeader header) {
        return readValues(in, charset, elementType, header, CsvListOptions.DEFAULT);
    }

    public <T> Iterable<T> readValues(InputStream in, Charset charset,
                                      Argument<T> elementType, CsvHeader header,
                                      CsvListOptions options) {
        return readValues(() -> newDecoder(in, charset), elementType, header, CsvRowTypeResolver.none(), options);
    }

    public <T> Iterable<T> readValues(InputStream in, Charset charset,
                                      Argument<T> elementType, CsvHeader header,
                                      CsvRowTypeResolver<T> resolver) {
        return readValues(() -> newDecoder(in, charset), elementType, header, resolver, CsvListOptions.DEFAULT);
    }

    /**
     * Reads records lazily. The decoder is opened when an iterator is created, so the result can
     * be iterated again if the supplier opens the input from the start.
     */
    private <T> Iterable<T> readValues(DecoderSupplier decoder, Argument<T> elementType, @Nullable CsvHeader header,
                                       CsvRowTypeResolver<T> resolver, CsvListOptions options) {
        CsvFormat.Shape shape = CsvIntrospection.recordFormatFor(elementType).shape();
        CsvFormat.Shape resolvedShape = shape == CsvFormat.Shape.INFER ? CsvFormat.Shape.MULTI : shape;
        return () -> new CsvRowIterator<>(decoder.get(), elementType, resolvedShape, header, resolver, options);
    }

    public <T> Iterable<T> readValues(Reader reader, Argument<T> elementType) {
        // For a Reader this is a one-shot; the caller must provide a fresh reader per iteration
        return readValues(() -> newDecoder(reader), elementType, null, CsvRowTypeResolver.none(), CsvListOptions.DEFAULT);
    }

    public <T> Iterable<T> readValues(Reader reader, Argument<T> elementType, CsvHeader header) {
        return readValues(reader, elementType, header, CsvListOptions.DEFAULT);
    }

    public <T> Iterable<T> readValues(Reader reader, Argument<T> elementType, CsvHeader header,
                                      CsvListOptions options) {
        return readValues(() -> newDecoder(reader), elementType, header, CsvRowTypeResolver.none(), options);
    }

    public <T> Iterable<T> readValues(Reader reader, Argument<T> elementType, CsvHeader header,
                                      CsvRowTypeResolver<T> resolver) {
        return readValues(() -> newDecoder(reader), elementType, header, resolver, CsvListOptions.DEFAULT);
    }

    // Convenience methods mirroring the legacy CsvMapper API for test compatibility
    public <T> Iterable<T> readAll(String value, Class<T> type) {
        CsvFormatConfig format = CsvIntrospection.formatFor(type);
        CsvFormat.Shape shape = format.shape() == CsvFormat.Shape.INFER ? CsvFormat.Shape.MULTI : format.shape();
        return new LazyCsvList<>(value.getBytes(DEFAULT_CHARSET), Argument.of(type), shape);
    }

    public <T> Iterable<T> readAll(String value, Class<T> type, CsvHeader header, CsvListOptions options) {
        byte[] bytes = value.getBytes(DEFAULT_CHARSET);
        return readValues(() -> newDecoder(new ByteArrayInputStream(bytes), DEFAULT_CHARSET),
            Argument.of(type), header, CsvRowTypeResolver.none(), options);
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

    public <T> @Nullable T read(List<String> value, Class<T> type) throws IOException {
        CsvFormatConfig format = CsvIntrospection.formatFor(type);
        Map<String, @Nullable String> row = CsvRecordMappings.rowToPropertyMap(format, value);
        Decoder rowDecoder = CsvDecoder.forRow(row, format.nullOnEmpty(), this::decodeCsvLine, streamLimits);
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

    public <T> String writeToString(Argument<T> elementType, Iterable<? extends T> values) throws IOException {
        ByteArrayOutputStream output = buffer();
        try {
            writeValues(output, DEFAULT_CHARSET, elementType, values);
            return output.toString(DEFAULT_CHARSET);
        } finally {
            releaseBuffer(output);
        }
    }

    public <T> String writeToString(Argument<T> elementType, Iterable<? extends T> values,
                                    Collection<String> header) throws IOException {
        ByteArrayOutputStream output = buffer();
        try {
            CsvHeader csvHeader = header.isEmpty() ? null : new CsvHeader(new ArrayList<>(header), CsvFormat.Header.PRESENT);
            writeValuesWithHeader(output, values, elementType, csvHeader, CsvListOptions.DEFAULT, DEFAULT_CHARSET);
            return output.toString(DEFAULT_CHARSET);
        } finally {
            releaseBuffer(output);
        }
    }

    public List<@Nullable String> writeAsLine(@Nullable Object value) throws IOException {
        if (value == null) {
            return List.of();
        }
        CsvFormatConfig format = CsvIntrospection.formatFor(value.getClass());
        try (CsvEncoder encoder = newEncoder(new ByteArrayOutputStream(), DEFAULT_CHARSET)) {
            encoder.setLineEncoder(this::encodeCsvLine);
            encoder.configure(format);
            serializeRuntimeTyped(encoder, value);
            return encoder.lastRow();
        }
    }

    @Override
    public byte[] writeValueAsBytes(@Nullable Object object) throws IOException {
        ByteArrayOutputStream output = buffer();
        try {
            writeValue(output, object);
            return output.toByteArray();
        } finally {
            releaseBuffer(output);
        }
    }

    @Override
    public <T> byte[] writeValueAsBytes(Argument<T> type, @Nullable T object) throws IOException {
        ByteArrayOutputStream output = buffer();
        try {
            writeValue(output, type, object);
            return output.toByteArray();
        } finally {
            releaseBuffer(output);
        }
    }

    /**
     * Returns a reusable {@link ByteArrayOutputStream} for {@link #writeValueAsBytes} and
     * {@link #writeToString}. The caller must hand the buffer back with {@link #releaseBuffer}
     * (typically in a {@code finally} block) so it can be reused by the next invocation and so
     * nested encodes restore the outer buffer on return.
     *
     * @return A reset output stream ready for writing
     */
    private ByteArrayOutputStream buffer() {
        Deque<ByteArrayOutputStream> stack = BUFFER_STACK.get();
        ByteArrayOutputStream output = stack.pollLast();
        if (output == null) {
            output = new ByteArrayOutputStream(256);
        }
        output.reset();
        return output;
    }

    /**
     * Returns a buffer previously obtained from {@link #buffer()} to the per-thread stack so it
     * can be reused. Safe to call from a {@code finally} block.
     *
     * @param output The buffer to release
     */
    private static void releaseBuffer(ByteArrayOutputStream output) {
        output.reset();
        BUFFER_STACK.get().addLast(output);
    }

    @Override
    public void updateValueFromTree(Object value, JsonNode tree) {
        throw new UnsupportedOperationException("CSV does not support updating from a JSON tree");
    }

    @Override
    public <T> T updateValue(T valueToUpdate, Argument<T> type, InputStream inputStream) {
        throw new UnsupportedOperationException("CSV does not support updating existing values");
    }

    @Override
    public <T> T updateValue(T valueToUpdate, Argument<T> type, byte[] byteArray) {
        throw new UnsupportedOperationException("CSV does not support updating existing values");
    }

    @Override
    public JsonStreamConfig getStreamConfig() {
        return JsonStreamConfig.DEFAULT;
    }

    private <T> void serialize(Encoder encoder, T object, Argument<T> type) throws IOException {
        try (Serializer.EncoderContext context = registry.newEncoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view))) {
            Serializer<? super T> serializer;
            if (encoder instanceof CsvEncoder && NEEDS_CSV_BEAN_SERDE.get(type.getType())) {
                // The registry serde does not understand CSV column semantics (renames, order,
                // ignores or inline cells), so use the CSV-aware runtime serde for this format.
                serializer = csvBeanSerializers.get(type.getType()).forDocument();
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
        private CsvRowIterator<T> rows;

        LazyCsvList(byte[] bytes, Argument<T> type, CsvFormat.Shape shape) {
            this.bytes = bytes;
            this.type = type;
            this.shape = shape;
        }

        private void fill(int index) {
            if (rows == null) {
                rows = iterator();
            }
            while (cache.size() <= index && rows.hasNext()) {
                cache.add(rows.next());
            }
        }

        @Override
        public T get(int index) {
            fill(index);
            return cache.get(index);
        }

        @Override
        public int size() {
            fill(Integer.MAX_VALUE);
            return cache.size();
        }

        @Override
        public CsvRowIterator<T> iterator() {
            // Every iterator parses the bytes again, so iteration does not buffer the items
            return new CsvRowIterator<>(newDecoder(new ByteArrayInputStream(bytes), DEFAULT_CHARSET),
                type, shape, null, CsvRowTypeResolver.none(), CsvListOptions.DEFAULT);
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
        /**
         * The format used to parse the document, including the header supplied by the caller.
         */
        private final CsvFormatConfig documentFormat;
        private final Map<Class<?>, RowReader<? extends T>> readers = new HashMap<>();
        private final CsvUnknownColumnPolicy unknownColumnPolicy;
        private Deserializer.@Nullable DecoderContext context;
        private int count = 0;
        private boolean prepared;
        private boolean available;
        private boolean closed;
        private boolean headerValidated;
        @Nullable
        private List<String> fileColumns;
        private @Nullable SubtypeNames subtypeNames;

        CsvRowIterator(CsvStreamDecoder decoder,
                       Argument<T> type,
                       CsvFormat.Shape shape,
                       @Nullable CsvHeader header,
                       CsvRowTypeResolver<T> resolver,
                       CsvListOptions options) {
            this.decoder = decoder;
            this.type = type;
            this.shape = shape;
            this.header = header;
            this.hasSubtypeRouting = isPolymorphic(type) || (header != null && hasSubtypes(type.getType()));
            this.resolver = resolver;
            CsvUnknownColumnPolicy policy = options.unknownColumns();
            this.unknownColumnPolicy = policy == null ? CsvUnknownColumnPolicy.IGNORE : policy;
            this.documentFormat = documentFormat(CsvIntrospection.recordFormatFor(type));
        }

        private CsvFormatConfig documentFormat(CsvFormatConfig format) {
            CsvFormatConfig result = format;
            if (header != null && header.mode() != CsvFormat.Header.INFER) {
                result = result.withHeader(header.mode());
            }
            if (result.hasHeader()) {
                return result;
            }
            // Without a header row the cells are bound to the columns by position
            List<String> columns = header != null ? header.columns() : recordColumns(type, format);
            return columns.equals(result.columns()) ? result : result.withColumns(true, columns);
        }

        private Deserializer.DecoderContext context() throws IOException {
            Deserializer.DecoderContext current = context;
            if (current == null) {
                current = registry.newDecoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view));
                context = current;
            }
            return current;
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
                    available = decoder.hasNextRow(documentFormat);
                    validateHeaderOnce();
                    prepared = true;
                    if (!available) {
                        close();
                    }
                } catch (IOException e) {
                    close();
                    throw new UncheckedIOException(e);
                } catch (RuntimeException e) {
                    close();
                    throw e;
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
            if (!documentFormat.hasHeader()) {
                return;
            }
            fileColumns = decoder.headerColumns();

            // An empty document has no header to validate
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
            // SINGLE rejects a second record. FIRST ends the iteration in hasNext.
            if (shape == CsvFormat.Shape.SINGLE && count >= 1) {
                close();
                throw new UncheckedIOException(new CsvShapeException(CsvFormat.Shape.SINGLE, count + 1));
            }
            try {
                // The row keeps the column names of the file until the type of the record is known,
                // because the mapping of the columns to properties depends on it
                Map<String, @Nullable String> row = projectRow(decoder.nextRow(documentFormat));
                T result = readRow(row, resolveRuntimeType(row));
                if (result == null) {
                    throw new NoSuchElementException();
                }
                count++;
                return result;
            } catch (IOException e) {
                // The caller has no way to release the document
                close();
                throw new UncheckedIOException(e);
            } catch (RuntimeException e) {
                close();
                throw e;
            }
        }

        /**
         * Projects a row onto the requested header columns. Missing columns become null and extra
         * columns are dropped.
         */
        private Map<String, @Nullable String> projectRow(Map<String, @Nullable String> row) {
            if (header == null) {
                return row;
            }
            Map<String, @Nullable String> projected = new LinkedHashMap<>(header.columns().size());
            for (String column : header.columns()) {
                projected.put(column, row.get(column));
            }
            return projected;
        }

        @SuppressWarnings("unchecked")
        private @Nullable T readRow(Map<String, @Nullable String> row, @Nullable Class<? extends T> runtimeType) throws IOException {
            if (runtimeType == null && hasSubtypeRouting && header != null) {
                throw new CsvException("Cannot resolve runtime type for row: discriminator column is missing from the file header or row");
            }
            Class<?> targetType = runtimeType == null ? type.getType() : runtimeType;
            RowReader<? extends T> reader = readers.get(targetType);
            if (reader == null) {
                reader = runtimeType == null
                    ? new RowReader<>(type, CsvIntrospection.recordFormatFor(type), createDeserializer(context(), type))
                    : createSubtypeReader(runtimeType);
                readers.put(targetType, reader);
            }
            return reader.read(row, context());
        }

        @SuppressWarnings("unchecked")
        private <S extends T> RowReader<S> createSubtypeReader(Class<S> runtimeType) throws IOException {
            if (!type.getType().isAssignableFrom(runtimeType)) {
                throw new CsvException("The row describes a " + runtimeType.getName() + ", which is not a " + type.getType().getName());
            }
            // The declared type can be a map, which has no CSV mapping of its own
            Deserializer<S> deserializer = (Deserializer<S>) (Deserializer<?>)
                new CsvBeanDeserializer(runtimeType, CsvObjectMapper.this::decodeCsvLine, context());
            return new RowReader<>(Argument.of(runtimeType), CsvIntrospection.formatFor(runtimeType), deserializer);
        }

        private @Nullable Class<? extends T> resolveRuntimeType(Map<String, @Nullable String> rawRow) throws IOException {
            boolean hasResolver = !Objects.equals(resolver, CsvRowTypeResolver.none());
            if (!hasResolver && !hasSubtypeRouting) {
                return null;
            }
            Map<String, @Nullable String> row = CsvRecordMappings.normalizeValues(documentFormat, rawRow);
            if (hasResolver) {
                Class<? extends T> resolved = resolver.resolve(row, type);
                if (resolved != null) {
                    return resolved;
                }
            }
            return hasSubtypeRouting ? resolveSubtype(row) : null;
        }

        @SuppressWarnings("unchecked")
        private @Nullable Class<? extends T> resolveSubtype(Map<String, @Nullable String> row) throws IOException {
            SubtypeNames names = subtypeNames;
            if (names == null) {
                names = resolveSubtypeNames(type.getType());
                subtypeNames = names;
            }
            String discriminatorValue = names.discriminator() == null ? null : row.get(names.discriminator());
            if (discriminatorValue == null) {
                // An empty cell is an unknown name too, but a missing column is not
                return row.containsKey(names.discriminator()) ? (Class<? extends T>) names.defaultType() : null;
            }
            Class<?> subtype = names.types().getOrDefault(discriminatorValue, names.defaultType());
            if (subtype == null && names.strict()) {
                throw new CsvException("Unknown discriminator value '" + discriminatorValue
                    + "' for type " + type.getType().getName()
                    + ". Expected one of: " + names.types().keySet());
            }
            return (Class<? extends T>) subtype;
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

    /**
     * Maps rows keyed by CSV column names to one type. The mapping is resolved once per type
     * instead of once per row.
     *
     * @param <T> The type of the records
     */
    private final class RowReader<T> {
        private final Argument<T> type;
        private final CsvFormatConfig format;
        private final CsvRecordMappings.ColumnMapping mapping;
        private final Deserializer<? extends T> deserializer;

        RowReader(Argument<T> type, CsvFormatConfig format, Deserializer<? extends T> deserializer) {
            this.type = type;
            this.format = format;
            this.mapping = CsvRecordMappings.mapping(format);
            this.deserializer = deserializer;
        }

        @Nullable T read(Map<String, @Nullable String> row, Deserializer.DecoderContext context) throws IOException {
            Map<String, @Nullable String> propertyRow = CsvRecordMappings.toPropertyMap(format, row, mapping);
            CsvDecoder rowDecoder = CsvDecoder.forRow(
                propertyRow, format.nullOnEmpty(), CsvObjectMapper.this::decodeCsvLine, streamLimits);
            return deserializeRow(rowDecoder, type, context, deserializer);
        }
    }

    /**
     * The subtypes of a type by discriminator value.
     *
     * @param discriminator The discriminator column, or {@code null} if there is none
     * @param types         The subtypes by name
     * @param defaultType   The type of records with an unknown name, or {@code null}
     * @param strict        Whether a record with an unknown name is an error
     */
    private record SubtypeNames(@Nullable String discriminator,
                                Map<String, Class<?>> types,
                                @Nullable Class<?> defaultType,
                                boolean strict) {
    }

    @FunctionalInterface
    private interface EncoderSupplier {
        CsvEncoder get() throws IOException;
    }

    @FunctionalInterface
    private interface DecoderSupplier {
        CsvStreamDecoder get();
    }
}
