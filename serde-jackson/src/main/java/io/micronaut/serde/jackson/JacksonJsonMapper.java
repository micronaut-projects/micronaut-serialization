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
package io.micronaut.serde.jackson;

import io.micronaut.context.annotation.BootstrapContextCompatible;
import io.micronaut.context.annotation.Primary;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.io.buffer.ByteBuffer;
import io.micronaut.core.io.buffer.ReadBuffer;
import io.micronaut.core.type.Argument;
import io.micronaut.jackson.core.parser.JacksonCoreParserFactory;
import io.micronaut.jackson.core.parser.JacksonCoreProcessor;
import io.micronaut.jackson.core.tree.JsonNodeTreeCodec;
import io.micronaut.jackson.core.tree.TreeGenerator;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.JsonStreamConfig;
import io.micronaut.json.JsonSyntaxException;
import io.micronaut.json.JsonValueBatchReader;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.UpdatingDeserializer;
import io.micronaut.serde.config.CoercionPolicy;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.support.util.BeanInitializations;
import io.micronaut.serde.support.util.JsonViewUtil;
import io.micronaut.serde.support.util.SpecificSerdeCache;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Processor;
import org.reactivestreams.Subscriber;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.ObjectWriteContext;
import tools.jackson.core.PrettyPrinter;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.TokenStreamLocation;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.core.exc.StreamWriteException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonFactoryBuilder;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.core.util.BufferRecycler;
import tools.jackson.core.util.ByteArrayBuilder;
import tools.jackson.core.util.DefaultPrettyPrinter;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Implementation of the {@link io.micronaut.json.JsonMapper} interface for Jackson.
 */
@Internal
@Singleton
@Primary
@BootstrapContextCompatible
public final class JacksonJsonMapper implements JacksonObjectMapper {

    private static final String VALUE_TO_UPDATE_NULL_MSG = "Value to update cannot be null";
    private static final String TYPE_NULL_MSG = "Type cannot be null";

    private final SerdeRegistry registry;
    private final JsonStreamConfig streamConfig;
    private final SerdeConfiguration serdeConfiguration;
    private final SerdeJacksonConfiguration jacksonConfiguration;
    private final JsonNodeTreeCodec treeCodec;
    @Nullable
    private final Class<?> view;
    private final Serializer.EncoderContext encoderContext;
    private final Deserializer.DecoderContext decoderContext;
    private final JsonFactory jsonFactory;
    private final Factories factories;
    private final LimitingStream.RemainingLimits streamLimits;
    private final CoercionPolicy coercionPolicy;
    @Nullable
    private final Argument<?> specificType;
    @Nullable
    private final Deserializer<?> specificDeserializer;
    @Nullable
    private final Serializer<?> specificSerializer;
    /**
     * The serializers and deserializers of the types read and written without a specific mapper,
     * which a call created without binding them to its document.
     */
    private final SpecificSerdeCache serdeCache = new SpecificSerdeCache();

    @Inject
    @Internal
    public JacksonJsonMapper(SerdeRegistry registry, SerdeConfiguration serdeConfiguration, SerdeJacksonConfiguration jacksonConfiguration) {
        this(registry, JsonStreamConfig.DEFAULT, serdeConfiguration, jacksonConfiguration, Factories.of(jacksonConfiguration), Object.class, null, null, null);
    }

    private JacksonJsonMapper(SerdeRegistry registry,
                              JsonStreamConfig streamConfig,
                              SerdeConfiguration serdeConfiguration,
                              SerdeJacksonConfiguration jacksonConfiguration,
                              Factories factories,
                              @Nullable Class<?> view,
                              @Nullable Argument<?> specificType,
                              @Nullable Deserializer<?> specificDeserializer,
                              @Nullable Serializer<?> serializer) {
        this.registry = registry;
        this.streamConfig = streamConfig;
        this.serdeConfiguration = serdeConfiguration;
        this.treeCodec = JsonNodeTreeCodec.getInstance().withConfig(streamConfig);
        this.view = view;
        this.encoderContext = registry.newEncoderContext(view);
        this.decoderContext = registry.newDecoderContext(view);
        this.jacksonConfiguration = jacksonConfiguration;
        // The mappers derived from this one share the factory, and with it the pool of buffers, unless
        // the Jackson configuration changes
        this.factories = factories;
        this.jsonFactory = factories.json();
        this.streamLimits = LimitingStream.limitsFromConfiguration(serdeConfiguration);
        this.coercionPolicy = CoercionPolicy.fromConfiguration(this.decoderContext.getDeserializationConfiguration().orElse(null));
        this.specificType = specificType;
        this.specificDeserializer = specificDeserializer;
        this.specificSerializer = serializer;
    }

    @Override
    public SerdeRegistry getSerdeRegistry() {
        return this.registry;
    }

    @Override
    public JsonMapper createSpecific(Argument<?> type) {
        @Nullable Class<?> viewClass = JsonViewUtil.extractView(serdeConfiguration, type, view);
        if (BeanInitializations.isActive()) {
            return new JacksonJsonMapper(registry, streamConfig, serdeConfiguration, jacksonConfiguration, factories, viewClass, type, null, null);
        }
        JacksonJsonMapper mapper;
        try {
            mapper = new JacksonJsonMapper(
                registry,
                streamConfig,
                serdeConfiguration,
                jacksonConfiguration,
                factories,
                view,
                type,
                registry.findDeserializer(type).createSpecific(decoderContext, (Argument) type),
                registry.findSerializer(type).createSpecific(encoderContext, (Argument) type)
            );
        } catch (Exception e) {
            // In a case of unknown type return this non-specific mapper
            mapper = this;
        }
        if (viewClass != view) {
            return new JacksonJsonMapper(registry, streamConfig, serdeConfiguration, jacksonConfiguration, factories, viewClass, specificType, specificDeserializer, specificSerializer);
        }
        return mapper;
    }

    @Override
    public ObjectMapper cloneWithConfiguration(@Nullable SerdeConfiguration configuration, @Nullable SerializationConfiguration serializationConfiguration, @Nullable DeserializationConfiguration deserializationConfiguration) {
        return cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration, null);
    }

    @Override
    public ObjectMapper cloneWithConfiguration(@Nullable SerdeConfiguration configuration,
                                               @Nullable SerializationConfiguration serializationConfiguration,
                                               @Nullable DeserializationConfiguration deserializationConfiguration,
                                               @Nullable SerdeIntrospections introspections) {
        JacksonJsonMapper clone = new JacksonJsonMapper(
            introspections == null
                ? registry.cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration)
                : registry.cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration, introspections),
            streamConfig,
            configuration == null ? this.serdeConfiguration : configuration,
            jacksonConfiguration,
            factories,
            view,
            null,
            null,
            null
        );
        // the specific serdes keep the serdes they resolved, so they are resolved again with the new configuration
        return specificType == null ? clone : (ObjectMapper) clone.createSpecific(specificType);
    }

    @Override
    public JacksonObjectMapper cloneWithConfiguration(SerdeJacksonConfiguration jacksonConfiguration) {
        return new JacksonJsonMapper(
            registry,
            streamConfig,
            serdeConfiguration,
            jacksonConfiguration,
            Factories.of(jacksonConfiguration),
            view,
            specificType,
            specificDeserializer,
            specificSerializer
        );
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void writeValue0(JsonGenerator gen, Object value) throws IOException {
        writeValue0(gen, value, (Class) value.getClass());
    }

    // type-safe helper method
    private <T> void writeValue0(JsonGenerator gen, T value, Class<T> type) throws IOException {
        writeValue(gen, value, Argument.of(type));
    }

    private <T> void writeValue(JsonGenerator gen, T value, Argument<T> argument) throws IOException {
        // A context lives for one document: managed references and object identities do not leak between documents
        try (var context = registry.newEncoderContext(JsonViewUtil.extractView(serdeConfiguration, argument, view))) {
            Serializer<? super T> serializer;
            if (isSpecificType(argument)) {
                serializer = specificSerializer != null
                    ? (Serializer<? super T>) specificSerializer
                    : findDeferredSerializer(context, argument);
            } else {
                serializer = (Serializer<? super T>) findSerializer(context, argument);
            }
            // the generator is one of the factory that this mapper builds
            final Encoder encoder = JacksonEncoder.createWithDefaultQuote(gen, streamLimits);
            serializer.serialize(encoder, context, argument, value);
        }
    }

    private <T> @Nullable T readValue(JsonParser parser, Argument<T> type) throws IOException {
        return readValue0(parser, type);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private <T> @Nullable T readValue0(JsonParser parser, Argument<?> type) throws IOException {
        // A context lives for one document: managed references and object identities do not leak between documents
        try (var context = registry.newDecoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view))) {
            Deserializer deserializer;
            if (isSpecificType(type)) {
                deserializer = specificDeserializer != null
                    ? specificDeserializer
                    : findDeferredDeserializer(context, type);
            } else {
                deserializer = findDeserializer(context, type);
            }
            final Decoder decoder = createDecoder(parser);
            return (T) deserializer.deserializeNullable(decoder, context, type);
        }
    }

    @Override
    public <T> @Nullable T readValueFromTree(JsonNode tree, Argument<T> type) throws IOException {
        return readValue(treeCodec.treeAsTokens(tree, ObjectReadContext.empty()), type);
    }

    @Override
    public JsonNode writeValueToTree(@Nullable Object value) throws IOException {
        if (value == null) {
            return JsonNode.nullNode();
        }
        TreeGenerator treeGenerator = treeCodec.createTreeGenerator();
        writeValue0(treeGenerator, value);
        return treeGenerator.getCompletedValue();
    }

    @Override
    public <T> JsonNode writeValueToTree(Argument<T> type, @Nullable T value) throws IOException {
        if (value == null) {
            return JsonNode.nullNode();
        }
        TreeGenerator treeGenerator = treeCodec.createTreeGenerator();
        writeValue(treeGenerator, value, type);
        return treeGenerator.getCompletedValue();
    }

    @Override
    public <T> @Nullable T readValue(InputStream inputStream, Argument<T> type) throws IOException {
        try (JsonParser parser = jsonFactory.createParser(inputStream)) {
            return readValue(parser, type);
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
        }
    }

    @Override
    public <T> @Nullable T readValue(byte[] byteArray, Argument<T> type) throws IOException {
        try (JsonParser parser = jsonFactory.createParser(byteArray)) {
            return readValue(parser, type);
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
        }
    }

    @Override
    public <T> @Nullable T readValue(ReadBuffer readBuffer, Argument<T> type) throws IOException {
        if (jsonFactory.isEnabled(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)) {
            // the location of an exception keeps the array it was read from, and the memory of the buffer may hold
            // other data by the time the location is printed
            return readValue(readBuffer.toArray(), type);
        }
        try {
            ReadResult<T> direct = readBuffer.useFastHeapBuffer(buffer -> {
                try (JsonParser parser = jsonFactory.createParser(buffer.array(),
                    buffer.arrayOffset() + buffer.position(), buffer.remaining())) {
                    return new ReadResult<>(readValue(parser, type));
                } catch (IOException e) {
                    throw new ReadBufferException(e);
                }
            });
            if (direct != null) {
                return direct.value();
            }
            try (InputStream stream = readBuffer.toInputStream()) {
                return readValue(stream, type);
            }
        } catch (ReadBufferException e) {
            throw e.exception;
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
        }
    }

    @Override
    public <T> @Nullable T readValue(ByteBuffer<?> byteBuffer, Argument<T> type) throws IOException {
        try (JsonParser parser = JacksonCoreParserFactory.createJsonParser(jsonFactory, byteBuffer)) {
            return readValue(parser, type);
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
        }
    }

    @Override
    public boolean supportsBatchReading() {
        return factories.batchElements() != null;
    }

    @Override
    public <T> JsonValueBatchReader<T> createBatchReader(byte[] bytes, int offset, int length, boolean arrayElements, boolean enclosed, Argument<T> type) throws IOException {
        JsonFactory batchElementsFactory = factories.batchElements();
        if (batchElementsFactory == null) {
            throw new UnsupportedOperationException("Batch reading is not supported by the settings of this mapper");
        }
        JsonParser parser;
        try {
            if (!arrayElements) {
                parser = jsonFactory.createParser(bytes, offset, length);
            } else if (enclosed) {
                // the brackets of the array are at bytes[offset - 1] and bytes[offset + length]
                parser = batchElementsFactory.createParser(bytes, offset - 1, length + 2);
            } else {
                // the bytes around the batch may belong to other buffers: brackets are added instead
                parser = batchElementsFactory.createParser(new ArrayElementsInputStream(bytes, offset, length));
            }
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
        }
        try {
            if (arrayElements && parser.nextToken() != JsonToken.START_ARRAY) {
                throw new IOException("Expected START_ARRAY token");
            }
            return new ParserBatchReader<>(parser, arrayElements, type);
        } catch (StreamReadException pe) {
            parser.close();
            throw new JsonSyntaxException(pe);
        } catch (IOException | RuntimeException | Error e) {
            parser.close();
            throw e;
        }
    }

    @Override
    public void writeValue(OutputStream outputStream, @Nullable Object object) throws IOException {
        try (JsonGenerator generator = createGenerator(outputStream)) {
            if (object == null) {
                generator.writeNull();
            } else {
                writeValue0(generator, object);
            }
        }
    }

    @Override
    public <T> void writeValue(OutputStream outputStream, Argument<T> type, @Nullable T object) throws IOException {
        try (JsonGenerator generator = createGenerator(outputStream)) {
            if (object == null) {
                generator.writeNull();
            } else {
                writeValue(generator, object, type);
            }
        }
    }

    @Override
    public byte[] writeValueAsBytes(@Nullable Object object) throws IOException {
        ChunkedByteArrayOutputStream out = new ChunkedByteArrayOutputStream();
        try (JsonGenerator generator = createGenerator(out)) {
            if (object == null) {
                generator.writeNull();
            } else {
                writeValue0(generator, object);
            }
        }
        return out.toByteArray();
    }

    @Override
    public <T> byte[] writeValueAsBytes(Argument<T> type, @Nullable T object) throws IOException {
        ChunkedByteArrayOutputStream out = new ChunkedByteArrayOutputStream();
        try (JsonGenerator generator = createGenerator(out)) {
            if (object == null) {
                generator.writeNull();
            } else {
                writeValue(generator, object, type);
            }
        }
        return out.toByteArray();
    }

    @Override
    public JsonStreamConfig getStreamConfig() {
        return streamConfig;
    }

    @Override
    public Processor<byte[], JsonNode> createReactiveParser(Consumer<Processor<byte[], JsonNode>> onSubscribe, boolean streamArray) {
        return new JacksonCoreProcessor(streamArray, jsonFactory, streamConfig) {
            @Override
            public void subscribe(Subscriber<? super JsonNode> downstreamSubscriber) {
                onSubscribe.accept(this);
                super.subscribe(downstreamSubscriber);
            }
        };
    }

    @Override
    public JsonMapper cloneWithViewClass(Class<?> viewClass) {
        return new JacksonJsonMapper(registry, streamConfig, serdeConfiguration, jacksonConfiguration, factories, viewClass, specificType, specificDeserializer, specificSerializer);
    }

    @Override
    public void updateValueFromTree(Object value, JsonNode tree) throws IOException {
        if (tree != null && value != null) {
            try (JsonParser parser = treeCodec.treeAsTokens(tree, ObjectReadContext.empty())) {
                updateValue(parser, value, (Argument<Object>) Argument.of(value.getClass()));
            }
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T updateValue(T valueToUpdate, @Nullable Object overrides) throws IOException {
        Objects.requireNonNull(valueToUpdate, VALUE_TO_UPDATE_NULL_MSG);
        return updateValue(valueToUpdate, (Argument<T>) Argument.of(valueToUpdate.getClass()), overrides);
    }

    @Override
    public <T> T updateValue(T valueToUpdate, Argument<T> type, @Nullable Object overrides) throws IOException {
        Objects.requireNonNull(valueToUpdate, VALUE_TO_UPDATE_NULL_MSG);
        Objects.requireNonNull(type, TYPE_NULL_MSG);
        if (overrides == null) {
            return valueToUpdate;
        }
        if (overrides instanceof JsonNode jsonNode) {
            try (JsonParser parser = treeCodec.treeAsTokens(jsonNode, ObjectReadContext.empty())) {
                return updateValue(parser, valueToUpdate, type);
            }
        }
        BufferRecycler bufferRecycler = jsonFactory._getBufferRecycler();
        try (ByteArrayBuilder bb = new ByteArrayBuilder(bufferRecycler)) {
            try (JsonGenerator generator = createGenerator(bb)) {
                writeValue0(generator, overrides);
            }
            try (JsonParser parser = jsonFactory.createParser(bb.getClearAndRelease())) {
                updateValue(parser, valueToUpdate, type);
            }
        } finally {
            bufferRecycler.releaseToPool();
        }
        return valueToUpdate;
    }

    @Override
    public <T> T updateValue(T valueToUpdate, Argument<T> type, InputStream inputStream) throws IOException {
        Objects.requireNonNull(valueToUpdate, VALUE_TO_UPDATE_NULL_MSG);
        Objects.requireNonNull(type, TYPE_NULL_MSG);
        Objects.requireNonNull(inputStream, "Input stream cannot be null");
        try (JsonParser parser = jsonFactory.createParser(inputStream)) {
            return updateValue(parser, valueToUpdate, type);
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
        }
    }

    @Override
    public <T> T updateValue(T valueToUpdate, Argument<T> type, byte[] byteArray) throws IOException {
        Objects.requireNonNull(valueToUpdate, VALUE_TO_UPDATE_NULL_MSG);
        Objects.requireNonNull(type, TYPE_NULL_MSG);
        Objects.requireNonNull(byteArray, "Byte array cannot be null");
        try (JsonParser parser = jsonFactory.createParser(byteArray)) {
            return updateValue(parser, valueToUpdate, type);
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
        }
    }

    @Override
    public <T> T updateValue(T valueToUpdate, Argument<T> type, ByteBuffer<?> byteBuffer) throws IOException {
        Objects.requireNonNull(valueToUpdate, VALUE_TO_UPDATE_NULL_MSG);
        Objects.requireNonNull(type, TYPE_NULL_MSG);
        Objects.requireNonNull(byteBuffer, "Byte buffer cannot be null");
        try (JsonParser parser = JacksonCoreParserFactory.createJsonParser(jsonFactory, byteBuffer)) {
            return updateValue(parser, valueToUpdate, type);
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
        }
    }

    private <T> T updateValue(JsonParser parser, T value, Argument<T> type) throws IOException {
        // A context lives for one document: managed references and object identities do not leak between documents
        try (var context = registry.newDecoderContext(JsonViewUtil.extractView(serdeConfiguration, type, view))) {
            boolean specific = isSpecificType(type);
            Argument<?> effectiveType = specific ? Objects.requireNonNull(specificType) : type;
            Deserializer<T> deserializer;
            if (specific) {
                if (specificDeserializer != null) {
                    deserializer = (Deserializer<T>) specificDeserializer;
                } else {
                    try {
                        deserializer = (Deserializer<T>) registry.findDeserializer(effectiveType).createSpecific(context, (Argument) effectiveType);
                    } catch (Exception e) {
                        effectiveType = type;
                        deserializer = (Deserializer<T>) context.findDeserializer(type).createSpecific(context, type);
                    }
                }
            } else {
                deserializer = (Deserializer<T>) context.findDeserializer(type).createSpecific(context, type);
            }
            if (!(deserializer instanceof UpdatingDeserializer<T>)) {
                deserializer = context.findDeserializer(Argument.OBJECT_ARGUMENT)
                    .createSpecific(context, (Argument) effectiveType);
            }
            if (!(deserializer instanceof UpdatingDeserializer<T> updatingDeserializer)) {
                throw new UnsupportedOperationException("Updating existing value of type [" + type + "] is not supported");
            }
            if (!parser.hasCurrentToken()) {
                parser.nextToken();
            }
            // for jackson compat we need to support deserializing null, but most deserializers don't support it.
            if (parser.currentToken() != JsonToken.VALUE_NULL) {
                final Decoder decoder = createDecoder(parser);
                updatingDeserializer.deserializeInto(decoder, context, type, value);
            }
        }
        return value;
    }

    private Decoder createDecoder(JsonParser parser) throws IOException {
        return JacksonDecoder.create(parser, streamLimits, coercionPolicy);
    }

    private Serializer<?> findSerializer(Serializer.EncoderContext context, Argument<?> type) throws IOException {
        return serdeCache.findSerializer(context, type);
    }

    private Deserializer<?> findDeserializer(Deserializer.DecoderContext context, Argument<?> type) throws IOException {
        return serdeCache.findDeserializer(context, type);
    }

    @SuppressWarnings("unchecked")
    private <T> Serializer<? super T> findDeferredSerializer(Serializer.EncoderContext context, Argument<T> argument) throws IOException {
        try {
            return (Serializer<? super T>) serdeCache.findSerializer(registry, context, Objects.requireNonNull(specificType));
        } catch (Exception e) {
            return context.findSerializer(argument).createSpecific(context, argument);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Deserializer<?> findDeferredDeserializer(Deserializer.DecoderContext context, Argument<?> type) throws IOException {
        try {
            return serdeCache.findDeserializer(registry, context, Objects.requireNonNull(specificType));
        } catch (Exception e) {
            return context.findDeserializer(type).createSpecific(context, (Argument) type);
        }
    }

    private boolean isSpecificType(Argument<?> type) {
        return specificType != null && (type == specificType || type.equalsType(specificType));
    }

    private JsonGenerator createGenerator(OutputStream outputStream) {
        if (jacksonConfiguration.isPrettyPrint()) {
            return jsonFactory.createGenerator(new PrettyPrintWriteContext(), outputStream);
        }
        return jsonFactory.createGenerator(outputStream);
    }

    /**
     * The factories of the parsers of this mapper.
     *
     * @param json          The factory of the parsers and generators
     * @param batchElements The factory of the parsers of a batch of array elements, or {@code null} if one parser
     *                      over the values of a batch could read them otherwise than a parser per value does
     */
    private record Factories(JsonFactory json, @Nullable JsonFactory batchElements) {

        static Factories of(SerdeJacksonConfiguration jacksonConfiguration) {
            JsonFactory json = buildJsonFactory(jacksonConfiguration);
            return new Factories(json, batchElementsFactory(json));
        }

        private static JsonFactory buildJsonFactory(SerdeJacksonConfiguration jacksonConfiguration) {
            JsonFactoryBuilder builder = JsonFactory.builder()
                .recyclerPool(jacksonConfiguration.createRecyclerPool());
            for (Map.Entry<TokenStreamFactory.Feature, Boolean> e : jacksonConfiguration.getJsonFactoryFeatures().entrySet()) {
                builder = builder.configure(e.getKey(), e.getValue());
            }
            for (Map.Entry<JsonReadFeature, Boolean> e : jacksonConfiguration.getJsonReadFeatures().entrySet()) {
                builder = builder.configure(e.getKey(), e.getValue());
            }
            for (Map.Entry<StreamReadFeature, Boolean> e : jacksonConfiguration.getStreamReadFeatures().entrySet()) {
                builder = builder.configure(e.getKey(), e.getValue());
            }
            for (Map.Entry<JsonWriteFeature, Boolean> e : jacksonConfiguration.getJsonWriteFeatures().entrySet()) {
                builder = builder.configure(e.getKey(), e.getValue());
            }
            for (Map.Entry<StreamWriteFeature, Boolean> e : jacksonConfiguration.getStreamWriteFeatures().entrySet()) {
                builder = builder.configure(e.getKey(), e.getValue());
            }
            return builder.build();
        }

        /**
         * A limit of the tokens or of the length of a document would count all the values of a batch together. The
         * values of a batch are split by standard JSON: a read feature that extends the syntax, e.g. single quoted
         * strings or comments, could have a parser of a whole batch join or split the values otherwise. An input
         * decorator would see one stream of the whole batch instead of each value. And the array around the elements
         * of a batch is one more level of nesting, which the factory of the batches of array elements allows.
         *
         * @param jsonFactory The factory of the parsers of single values
         * @return The factory of the parsers of a batch of array elements, or {@code null}
         */
        private static @Nullable JsonFactory batchElementsFactory(JsonFactory jsonFactory) {
            if (jsonFactory.getClass() != JsonFactory.class) {
                // a subclass may create other parsers than the factory rebuilt below
                return null;
            }
            StreamReadConstraints constraints = jsonFactory.streamReadConstraints();
            if (constraints.hasMaxTokenCount()
                || constraints.hasMaxDocumentLength()
                || constraints.getMaxNestingDepth() == Integer.MAX_VALUE
                || jsonFactory.getInputDecorator() != null) {
                return null;
            }
            for (JsonReadFeature feature : JsonReadFeature.values()) {
                if (jsonFactory.isEnabled(feature)) {
                    return null;
                }
            }
            return jsonFactory.rebuild()
                .streamReadConstraints(constraints.rebuild().maxNestingDepth(constraints.getMaxNestingDepth() + 1).build())
                .build();
        }
    }

    /**
     * Reads the values of a batch with one parser. Each value is read as {@link #readValue(byte[], Argument)} reads
     * it alone: with a decoder and a decoder context of its own.
     *
     * @param <T> The type of the values
     */
    private final class ParserBatchReader<T> implements JsonValueBatchReader<T> {
        private final JsonParser parser;
        private final boolean arrayElements;
        private final Argument<T> type;
        /**
         * The nesting depth of the parser between two values.
         */
        private final int depth;
        /**
         * Whether the parser points at the first token of the next value.
         */
        private boolean atValue;
        private boolean done;
        /**
         * In a JSON stream, the offset of the end of the last value if it was {@code true}, {@code false} or
         * {@code null}, else {@code -1}.
         */
        private long keywordEnd = -1;

        ParserBatchReader(JsonParser parser, boolean arrayElements, Argument<T> type) {
            this.parser = parser;
            this.arrayElements = arrayElements;
            this.type = type;
            this.depth = parser.streamReadContext().getNestingDepth();
        }

        /**
         * Move the parser to the first token of the next value.
         *
         * @return Whether there is a next value
         * @throws JsonSyntaxException If a value follows a top-level keyword without whitespace
         */
        private boolean advance() throws JsonSyntaxException {
            if (atValue) {
                return true;
            }
            if (done) {
                return false;
            }
            JsonToken token = parser.nextToken();
            if (token == null || arrayElements && token == JsonToken.END_ARRAY) {
                done = true;
                return false;
            }
            if (!arrayElements) {
                checkSeparated(token);
            }
            atValue = true;
            return true;
        }

        /**
         * The readers that split a JSON stream into values need whitespace after a top-level scalar. A parser checks
         * it after a number itself, but takes a keyword as ended by any byte that cannot continue it, e.g.
         * {@code true"false"} as two values.
         */
        private void checkSeparated(JsonToken token) throws JsonSyntaxException {
            int keywordLength = switch (token) {
                case VALUE_TRUE, VALUE_NULL -> 4;
                case VALUE_FALSE -> 5;
                default -> 0;
            };
            if (keywordEnd < 0 && keywordLength == 0) {
                return;
            }
            long start = tokenStart();
            if (keywordEnd >= 0 && start == keywordEnd) {
                throw new JsonSyntaxException("After top-level scalars, there must be whitespace before the next node");
            }
            keywordEnd = keywordLength == 0 || start < 0 ? -1 : start + keywordLength;
        }

        /**
         * @return The offset of the current token in the bytes, or in the characters of a parser that decodes the
         * bytes to characters, e.g. without canonicalized property names: those are bytes in a keyword
         */
        private long tokenStart() {
            TokenStreamLocation location = parser.currentTokenLocation();
            long start = location.getByteOffset();
            return start < 0 ? location.getCharOffset() : start;
        }

        @Override
        public boolean hasNext() throws IOException {
            try {
                return advance();
            } catch (StreamReadException pe) {
                throw new JsonSyntaxException(pe);
            }
        }

        @Override
        public @Nullable T next() throws IOException {
            try {
                if (!advance()) {
                    return null;
                }
                atValue = false;
                T value = readValue(parser, type);
                // a deserializer may leave the rest of a value unread, which a value read alone ignores: the rest
                // is read, so that the parser is between two values again
                while (parser.streamReadContext().getNestingDepth() > depth) {
                    if (parser.nextToken() == null) {
                        throw new EOFException("Unexpected end of the JSON value");
                    }
                }
                return value;
            } catch (StreamReadException pe) {
                throw new JsonSyntaxException(pe);
            }
        }

        @Override
        public void skip() throws IOException {
            try {
                if (advance()) {
                    atValue = false;
                    // a parser decodes a string when it is asked for, and skipChildren only skips the tokens of an
                    // object or an array
                    parser.finishToken();
                    parser.skipChildren();
                }
            } catch (StreamReadException pe) {
                throw new JsonSyntaxException(pe);
            }
        }

        @Override
        public void close() {
            parser.close();
        }
    }

    /**
     * The value read from a buffer, which can be {@code null}.
     *
     * @param value The value
     * @param <T>   The type of the value
     */
    private record ReadResult<T>(@Nullable T value) {
    }

    /**
     * Carries a checked exception out of the callback of a {@link ReadBuffer}. A type of its own, so that the unchecked
     * exceptions of a deserializer are not unwrapped.
     */
    private static final class ReadBufferException extends RuntimeException {
        private final transient IOException exception;

        ReadBufferException(IOException exception) {
            super(exception);
            this.exception = exception;
        }
    }

    /**
     * The bytes of a batch of array elements between the brackets of an array, without a copy of the bytes.
     */
    private static final class ArrayElementsInputStream extends InputStream {
        private final byte[] bytes;
        private final int end;
        private int position;
        private boolean started;
        private boolean ended;

        ArrayElementsInputStream(byte[] bytes, int offset, int length) {
            this.bytes = bytes;
            this.position = offset;
            this.end = offset + length;
        }

        @Override
        public int read() {
            if (!started) {
                started = true;
                return '[';
            }
            if (position < end) {
                return bytes[position++] & 0xFF;
            }
            if (!ended) {
                ended = true;
                return ']';
            }
            return -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            Objects.checkFromIndexSize(off, len, b.length);
            if (len == 0) {
                return 0;
            }
            int count = 0;
            if (!started) {
                started = true;
                b[off + count++] = '[';
            }
            int n = Math.min(len - count, end - position);
            if (n > 0) {
                System.arraycopy(bytes, position, b, off + count, n);
                position += n;
                count += n;
            }
            if (count < len && position == end && !ended) {
                ended = true;
                b[off + count++] = ']';
            }
            return count == 0 ? -1 : count;
        }

        @Override
        public int available() {
            return (started ? 0 : 1) + end - position + (ended ? 0 : 1);
        }
    }

    /**
     * Captures a single {@link #write(byte[], int, int)} flush (the common case when Jackson's
     * internal generator buffer holds the entire JSON document) in one copy without acquiring a
     * second {@link BufferRecycler}, and collects additional flushes as fixed chunks that are
     * assembled once in {@link #toByteArray()} without repeated buffer-growth copies.
     */
    private static final class ChunkedByteArrayOutputStream extends OutputStream {
        private static final byte[] EMPTY = new byte[0];

        private byte @Nullable [] firstChunk;
        @Nullable
        private List<byte[]> moreChunks;
        private int totalLength;

        @Override
        public void write(int b) {
            appendChunk(new byte[] {(byte) b});
        }

        @Override
        public void write(byte[] b, int off, int len) {
            if (len > 0) {
                appendChunk(Arrays.copyOfRange(b, off, off + len));
            }
        }

        private void appendChunk(byte[] chunk) {
            totalLength = Math.addExact(totalLength, chunk.length);
            if (firstChunk == null) {
                firstChunk = chunk;
                return;
            }
            List<byte[]> chunks = moreChunks;
            if (chunks == null) {
                chunks = new ArrayList<>(4);
                moreChunks = chunks;
            }
            chunks.add(chunk);
        }

        byte[] toByteArray() {
            byte[] first = firstChunk;
            if (first == null) {
                return EMPTY;
            }
            List<byte[]> chunks = moreChunks;
            if (chunks == null) {
                return first;
            }
            byte[] result = new byte[totalLength];
            int offset = first.length;
            System.arraycopy(first, 0, result, 0, offset);
            for (byte[] chunk : chunks) {
                System.arraycopy(chunk, 0, result, offset, chunk.length);
                offset += chunk.length;
            }
            return result;
        }
    }

    private final class PrettyPrintWriteContext extends ObjectWriteContext.Base {
        @Override
        public PrettyPrinter getPrettyPrinter() {
            return new DefaultPrettyPrinter();
        }

        @Override
        public void writeValue(JsonGenerator g, Object value) {
            try {
                writeValue0(g, value);
            } catch (IOException e) {
                throw new StreamWriteException(g, e);
            }
        }
    }
}
