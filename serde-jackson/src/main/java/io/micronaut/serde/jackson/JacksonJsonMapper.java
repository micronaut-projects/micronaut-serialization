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
import io.micronaut.core.type.Argument;
import io.micronaut.jackson.core.parser.JacksonCoreParserFactory;
import io.micronaut.jackson.core.parser.JacksonCoreProcessor;
import io.micronaut.jackson.core.tree.JsonNodeTreeCodec;
import io.micronaut.jackson.core.tree.TreeGenerator;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.JsonStreamConfig;
import io.micronaut.json.JsonSyntaxException;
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
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.core.exc.StreamWriteException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonFactoryBuilder;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.core.util.BufferRecycler;
import tools.jackson.core.util.ByteArrayBuilder;
import tools.jackson.core.util.DefaultPrettyPrinter;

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
        this(registry, JsonStreamConfig.DEFAULT, serdeConfiguration, jacksonConfiguration, buildJsonFactory(jacksonConfiguration), Object.class, null, null, null);
    }

    private JacksonJsonMapper(SerdeRegistry registry,
                              JsonStreamConfig streamConfig,
                              SerdeConfiguration serdeConfiguration,
                              SerdeJacksonConfiguration jacksonConfiguration,
                              JsonFactory jsonFactory,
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
        this.jsonFactory = jsonFactory;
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
            return new JacksonJsonMapper(registry, streamConfig, serdeConfiguration, jacksonConfiguration, jsonFactory, viewClass, type, null, null);
        }
        JacksonJsonMapper mapper;
        try {
            mapper = new JacksonJsonMapper(
                registry,
                streamConfig,
                serdeConfiguration,
                jacksonConfiguration,
                jsonFactory,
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
            return new JacksonJsonMapper(registry, streamConfig, serdeConfiguration, jacksonConfiguration, jsonFactory, viewClass, specificType, specificDeserializer, specificSerializer);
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
            jsonFactory,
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
            buildJsonFactory(jacksonConfiguration),
            view,
            specificType,
            specificDeserializer,
            specificSerializer
        );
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
            final Encoder encoder = JacksonEncoder.create(gen, streamLimits);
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
    public <T> @Nullable T readValue(ByteBuffer<?> byteBuffer, Argument<T> type) throws IOException {
        try (JsonParser parser = JacksonCoreParserFactory.createJsonParser(jsonFactory, byteBuffer)) {
            return readValue(parser, type);
        } catch (StreamReadException pe) {
            throw new JsonSyntaxException(pe);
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
        return new JacksonJsonMapper(registry, streamConfig, serdeConfiguration, jacksonConfiguration, jsonFactory, viewClass, specificType, specificDeserializer, specificSerializer);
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
