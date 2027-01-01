package io.micronaut.serde.support.deserializers;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.type.Argument;
import io.micronaut.json.JsonMapper;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.annotation.SerdeableGenerated;
import io.micronaut.serde.exceptions.SerdeException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReentrantInitializationTest {

    @Test
    void reentrantLeafDecodeThroughBaseDuringLeafPropertyInit() throws Exception {
        try (ApplicationContext ctx = ApplicationContext.run(Map.of(
            "spec.name", "reentrantSelfDecodeRepro",
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            JsonMapper mapper = ctx.getBean(JsonMapper.class);
            DeserState.MAPPER.set(mapper);
            DeserState.TRIGGERED.set(false);
            try {
                // ReentrantTriggerDeserializer.createSpecific reads Leaf through Base, with a property that
                // has no deserializer yet, while Leaf is being initialized
                Exception e = assertThrows(Exception.class, () ->
                    mapper.readValue("{\"type\":\"leaf\",\"first\":\"a\",\"second\":\"b\"}", ReentrantBase.class));
                assertCause(e, "Unable to deserialize property [second]");
            } finally {
                DeserState.MAPPER.set(null);
                DeserState.TRIGGERED.set(false);
            }
        }
    }

    @Test
    void reentrantSelfSerializeDuringPropertyInit() throws Exception {
        try (ApplicationContext ctx = ApplicationContext.run(Map.of(
            "spec.name", "reentrantSelfSerializeRepro",
            "micronaut.serde.serialization.disable-generated-serializer", true
        ))) {
            JsonMapper mapper = ctx.getBean(JsonMapper.class);
            SerState.MAPPER.set(mapper);
            SerState.TRIGGERED.set(false);
            try {
                Exception e = assertThrows(Exception.class, () ->
                    mapper.writeValueAsString(new ReentrantSerBean(new SerTrigger("a"), "b")));
                assertCause(e, "Unable to serialize property [first]");
            } finally {
                SerState.MAPPER.set(null);
                SerState.TRIGGERED.set(false);
            }
        }
    }

    @Test
    void reentrantReadOfAnySetterValueDuringPropertyInit() throws Exception {
        assertTypedValueReadFails(AnySetterBean.class);
    }

    @Test
    void reentrantReadOfUnwrappedMapValueDuringPropertyInit() throws Exception {
        assertTypedValueReadFails(UnwrappedMapBean.class);
    }

    @Test
    void reentrantReadOfExplicitNullPrimitiveKeepsTheValue() throws Exception {
        try (ApplicationContext ctx = ApplicationContext.run(Map.of(
            "spec.name", "reentrantNullPrimitive",
            "micronaut.serde.deserialization.fail-on-null-for-primitives", false,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            JsonMapper mapper = ctx.getBean(JsonMapper.class);
            NullState.MAPPER.set(mapper);
            NullState.NESTED.set(null);
            try {
                mapper.readValue("{\"first\":\"a\"}", NullPrimitiveBean.class);
                assertEquals(7, Objects.requireNonNull(NullState.NESTED.get()).getCount());
            } finally {
                NullState.MAPPER.set(null);
                NullState.NESTED.set(null);
            }
        }
    }

    @Test
    void reentrantReadOmittingNonNullBeanProperty() throws Exception {
        try (ApplicationContext ctx = ApplicationContext.run(Map.of(
            "spec.name", "reentrantOmitted",
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            JsonMapper mapper = ctx.getBean(JsonMapper.class);
            OmittedState.MAPPER.set(mapper);
            try {
                Exception e = assertThrows(Exception.class, () -> mapper.readValue("{\"first\":\"a\"}", OmittedBean.class));
                assertCause(e, "Unable to deserialize property [nested]");
            } finally {
                OmittedState.MAPPER.set(null);
            }
        }
    }

    private void assertTypedValueReadFails(Class<?> type) throws Exception {
        try (ApplicationContext ctx = ApplicationContext.run(Map.of(
            "spec.name", "reentrantTypedValue",
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            JsonMapper mapper = ctx.getBean(JsonMapper.class);
            TypedState.MAPPER.set(mapper);
            TypedState.TYPE.set(type);
            try {
                // the nested read must not decode "1" as an arbitrary value where an Integer is declared
                Exception e = assertThrows(Exception.class, () -> mapper.readValue("{\"first\":\"a\"}", type));
                assertCause(e, "Unable to deserialize the values of");
            } finally {
                TypedState.MAPPER.set(null);
                TypedState.TYPE.set(null);
            }
        }
    }

    private static void assertCause(Throwable failure, String message) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof SerdeException && t.getMessage().startsWith(message)) {
                return;
            }
        }
        throw new AssertionError("Missing SerdeException starting with: " + message, failure);
    }

    static final class DeserState {
        static final AtomicReference<JsonMapper> MAPPER = new AtomicReference<>();
        static final AtomicBoolean TRIGGERED = new AtomicBoolean();
    }

    static final class DeserTrigger {
        private final String value;

        DeserTrigger(String value) {
            this.value = value;
        }

        String value() {
            return value;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes(@JsonSubTypes.Type(value = ReentrantLeaf.class, name = "leaf"))
    interface ReentrantBase {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record ReentrantLeaf(@Nullable DeserTrigger first, @Nullable String second) implements ReentrantBase {
    }

    @Singleton
    @Requires(property = "spec.name", value = "reentrantSelfDecodeRepro")
    static class ReentrantTriggerDeserializer implements Deserializer<DeserTrigger> {
        @Override
        public Deserializer<DeserTrigger> createSpecific(DecoderContext context, Argument<? super DeserTrigger> type) throws SerdeException {
            JsonMapper mapper = DeserState.MAPPER.get();
            if (mapper != null && DeserState.TRIGGERED.compareAndSet(false, true)) {
                try {
                    mapper.readValue("{\"type\":\"leaf\",\"second\":\"nested\"}", ReentrantBase.class);
                } catch (IOException e) {
                    throw new SerdeException("Nested read failed", e);
                }
            }
            return this;
        }

        @Override
        public DeserTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super DeserTrigger> type) throws IOException {
            return new DeserTrigger(decoder.decodeString());
        }
    }

    static final class SerState {
        static final AtomicReference<JsonMapper> MAPPER = new AtomicReference<>();
        static final AtomicBoolean TRIGGERED = new AtomicBoolean();
    }

    static final class SerTrigger {
        private final String value;

        SerTrigger(String value) {
            this.value = value;
        }

        String value() {
            return value;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record ReentrantSerBean(@Nullable SerTrigger first, @Nullable String second) {
    }

    @Singleton
    @Requires(property = "spec.name", value = "reentrantSelfSerializeRepro")
    static class ReentrantTriggerSerializer implements Serializer<SerTrigger> {
        @Override
        public Serializer<SerTrigger> createSpecific(EncoderContext context, Argument<? extends SerTrigger> type) throws SerdeException {
            JsonMapper mapper = SerState.MAPPER.get();
            if (mapper != null && SerState.TRIGGERED.compareAndSet(false, true)) {
                try {
                    mapper.writeValueAsString(new ReentrantSerBean(null, "nested"));
                } catch (IOException e) {
                    throw new SerdeException("Nested write failed", e);
                }
            }
            return this;
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends SerTrigger> type, SerTrigger value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    static final class TypedState {
        static final AtomicReference<JsonMapper> MAPPER = new AtomicReference<>();
        static final AtomicReference<Class<?>> TYPE = new AtomicReference<>();
    }

    static final class TypedTrigger {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class AnySetterBean {
        private final Map<String, Integer> values = new HashMap<>();
        private @Nullable TypedTrigger first;

        public @Nullable TypedTrigger getFirst() {
            return first;
        }

        public void setFirst(@Nullable TypedTrigger first) {
            this.first = first;
        }

        @JsonAnySetter
        void put(String key, Integer value) {
            values.put(key, value);
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class UnwrappedMapBean {
        private @Nullable TypedTrigger first;
        @JsonUnwrapped
        private Map<String, Integer> values = new HashMap<>();

        public @Nullable TypedTrigger getFirst() {
            return first;
        }

        public void setFirst(@Nullable TypedTrigger first) {
            this.first = first;
        }

        public Map<String, Integer> getValues() {
            return values;
        }

        public void setValues(Map<String, Integer> values) {
            this.values = values;
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "reentrantTypedValue")
    static class TypedTriggerDeserializer implements Deserializer<TypedTrigger> {
        @Override
        public Deserializer<TypedTrigger> createSpecific(DecoderContext context, Argument<? super TypedTrigger> type) throws SerdeException {
            JsonMapper mapper = TypedState.MAPPER.getAndSet(null);
            if (mapper != null) {
                try {
                    mapper.readValue("{\"other\":\"1\"}", TypedState.TYPE.get());
                } catch (IOException e) {
                    throw new SerdeException("Nested read failed", e);
                }
            }
            return this;
        }

        @Override
        public TypedTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super TypedTrigger> type) throws IOException {
            decoder.skipValue();
            return new TypedTrigger();
        }
    }

    static final class NullState {
        static final AtomicReference<JsonMapper> MAPPER = new AtomicReference<>();
        static final AtomicReference<NullPrimitiveBean> NESTED = new AtomicReference<>();
    }

    static final class NullTrigger {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class NullPrimitiveBean {
        private @Nullable NullTrigger first;
        private int count = 7;

        public @Nullable NullTrigger getFirst() {
            return first;
        }

        public void setFirst(@Nullable NullTrigger first) {
            this.first = first;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "reentrantNullPrimitive")
    static class NullTriggerDeserializer implements Deserializer<NullTrigger> {
        @Override
        public Deserializer<NullTrigger> createSpecific(DecoderContext context, Argument<? super NullTrigger> type) throws SerdeException {
            JsonMapper mapper = NullState.MAPPER.getAndSet(null);
            if (mapper != null) {
                try {
                    NullState.NESTED.set(mapper.readValue("{\"count\":null}", NullPrimitiveBean.class));
                } catch (IOException e) {
                    throw new SerdeException("Nested read failed", e);
                }
            }
            return this;
        }

        @Override
        public NullTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super NullTrigger> type) throws IOException {
            decoder.skipValue();
            return new NullTrigger();
        }
    }

    static final class OmittedState {
        static final AtomicReference<JsonMapper> MAPPER = new AtomicReference<>();
    }

    static final class OmittedTrigger {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class NestedValue {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class OmittedBean {
        private @Nullable OmittedTrigger first;
        private NestedValue nested = new NestedValue();

        public @Nullable OmittedTrigger getFirst() {
            return first;
        }

        public void setFirst(@Nullable OmittedTrigger first) {
            this.first = first;
        }

        public NestedValue getNested() {
            return nested;
        }

        public void setNested(NestedValue nested) {
            this.nested = nested;
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "reentrantOmitted")
    static class OmittedTriggerDeserializer implements Deserializer<OmittedTrigger> {
        @Override
        public Deserializer<OmittedTrigger> createSpecific(DecoderContext context, Argument<? super OmittedTrigger> type) throws SerdeException {
            JsonMapper mapper = OmittedState.MAPPER.getAndSet(null);
            if (mapper != null) {
                try {
                    mapper.readValue("{}", OmittedBean.class);
                } catch (IOException e) {
                    throw new SerdeException("Nested read failed", e);
                }
            }
            return this;
        }

        @Override
        public OmittedTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super OmittedTrigger> type) throws IOException {
            decoder.skipValue();
            return new OmittedTrigger();
        }
    }
}
