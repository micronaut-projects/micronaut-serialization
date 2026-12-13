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
package io.micronaut.serde.support.deserializers;

import com.fasterxml.jackson.annotation.JsonMerge;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.StringUtils;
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
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.util.BeanInitializations;
import io.micronaut.serde.support.util.JsonNodeDecoder;
import io.micronaut.serde.support.util.JsonNodeEncoder;
import io.micronaut.serde.util.DocumentContextTracker;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Reproduces concurrent cold-start initialization races in cyclic {@link DeserBean}
 * and {@link io.micronaut.serde.support.serializers.SerBean} graphs.
 */
class ConcurrentCyclicDeserBeanInitTest {

    private static final String ENABLED_PROPERTY = "test.concurrent.cyclic.init";

    @Test
    void concurrentColdDeserializationOfSelfRecursiveDeductionPolymorphicType() throws Exception {
        String filterJson = """
            {"filter":{"candidates":[{"symbol":"SPY"}],"gate":"ok"}}""";

        try (ApplicationContext context = ApplicationContext.run(Map.of(ENABLED_PROPERTY, StringUtils.TRUE))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<DeductionNode> first = executor.submit(() -> mapper.readValue(filterJson, DeductionNode.class));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach gate initialization");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<DeductionNode> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.readValue(filterJson, DeductionNode.class);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                DeductionFilterNode firstResult = assertInstanceOf(DeductionFilterNode.class, first.get(5, TimeUnit.SECONDS));
                DeductionFilterNode secondResult = assertInstanceOf(DeductionFilterNode.class, second.get(5, TimeUnit.SECONDS));

                assertEquals("ok", firstResult.filter().gate().value());
                assertEquals("ok", secondResult.filter().gate().value());
                assertEquals("SPY", assertInstanceOf(DeductionLeafNode.class, firstResult.filter().candidates().get(0)).symbol());
                assertEquals("SPY", assertInstanceOf(DeductionLeafNode.class, secondResult.filter().candidates().get(0)).symbol());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentColdDeserializationOfSelfRecursiveNamedPolymorphicType() throws Exception {
        String filterJson = """
            {"type":"filter","filter":{"candidates":[{"type":"leaf","symbol":"SPY"}],"gate":"ok"}}""";

        try (ApplicationContext context = ApplicationContext.run(Map.of(ENABLED_PROPERTY, StringUtils.TRUE))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<NamedNode> first = executor.submit(() -> mapper.readValue(filterJson, NamedNode.class));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach gate initialization");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<NamedNode> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.readValue(filterJson, NamedNode.class);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                NamedFilterNode firstResult = assertInstanceOf(NamedFilterNode.class, first.get(5, TimeUnit.SECONDS));
                NamedFilterNode secondResult = assertInstanceOf(NamedFilterNode.class, second.get(5, TimeUnit.SECONDS));

                assertEquals("ok", firstResult.filter().gate().value());
                assertEquals("ok", secondResult.filter().gate().value());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentColdDeserializationOfMutuallyRecursiveRuntimeBeans() throws Exception {
        String aJson = """
            {"items":[{"owners":[]}],"gate":"a-ok"}""";
        String bJson = """
            {"owners":[{"items":[],"gate":"b-ok"}]}""";

        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<CycleA> first = executor.submit(() -> mapper.readValue(aJson, CycleA.class));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach gate initialization");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<CycleB> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.readValue(bJson, CycleB.class);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                CycleA firstResult = first.get(5, TimeUnit.SECONDS);
                CycleB secondResult = second.get(5, TimeUnit.SECONDS);

                assertEquals("a-ok", firstResult.gate().value());
                assertEquals("b-ok", secondResult.owners().get(0).gate().value());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentColdSerializationOfMutuallyRecursiveRuntimeBeans() throws Exception {
        CycleA aValue = new CycleA(List.of(new CycleB(List.of())), new GateValue("a-ok"));
        CycleB bValue = new CycleB(List.of(new CycleA(List.of(), new GateValue("b-ok"))));

        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.serialization.disable-generated-serializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<String> first = executor.submit(() -> mapper.writeValueAsString(aValue));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach gate initialization");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<String> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.writeValueAsString(bValue);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                assertEquals("{\"items\":[{}],\"gate\":\"a-ok\"}", first.get(5, TimeUnit.SECONDS));
                assertEquals("{\"owners\":[{\"gate\":\"b-ok\"}]}", second.get(5, TimeUnit.SECONDS));
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentColdDeserializationOfSupertypeAndSubtypeDoesNotDeadlockOrFail() throws Exception {
        String filterJson = """
            {"filter":{"candidates":[{"symbol":"SPY"}],"gate":"ok"}}""";

        try (ApplicationContext context = ApplicationContext.run(Map.of(ENABLED_PROPERTY, StringUtils.TRUE))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<DeductionNode> supertypeCall = executor.submit(() -> mapper.readValue(filterJson, DeductionNode.class));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach gate initialization");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<DeductionFilterNode> subtypeCall = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.readValue(filterJson, DeductionFilterNode.class);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(subtypeCall, secondThread);
                gate.releaseFirst();

                DeductionFilterNode firstResult = assertInstanceOf(DeductionFilterNode.class, supertypeCall.get(5, TimeUnit.SECONDS));
                DeductionFilterNode secondResult = subtypeCall.get(5, TimeUnit.SECONDS);

                assertEquals("ok", firstResult.filter().gate().value());
                assertEquals("ok", secondResult.filter().gate().value());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentColdDeserializationOfSubtypeThenSupertypeDoesNotDeadlockOrFail() throws Exception {
        String filterJson = """
            {"filter":{"candidates":[{"symbol":"SPY"}],"gate":"ok"}}""";

        try (ApplicationContext context = ApplicationContext.run(Map.of(ENABLED_PROPERTY, StringUtils.TRUE))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<DeductionFilterNode> subtypeCall = executor.submit(() -> mapper.readValue(filterJson, DeductionFilterNode.class));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach gate initialization");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<DeductionNode> supertypeCall = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.readValue(filterJson, DeductionNode.class);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(supertypeCall, secondThread);
                gate.releaseFirst();

                DeductionFilterNode firstResult = subtypeCall.get(5, TimeUnit.SECONDS);
                DeductionFilterNode secondResult = assertInstanceOf(DeductionFilterNode.class, supertypeCall.get(5, TimeUnit.SECONDS));

                assertEquals("ok", firstResult.filter().gate().value());
                assertEquals("ok", secondResult.filter().gate().value());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void failedCyclicDeserializationRollsBackAndRetriesWithoutNpe() {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);

            SerdeException first = assertThrows(SerdeException.class,
                () -> mapper.readValue("{\"items\":[{\"owners\":[]}],\"broken\":\"x\"}", FailingCycleA.class));
            assertTrue(first.getMessage().contains("Cannot find deserializer"));
            assertFalse(containsNullPointerException(first));

            SerdeException second = assertThrows(SerdeException.class,
                () -> mapper.readValue("{\"owners\":[{\"items\":[],\"broken\":\"x\"}]}", FailingCycleB.class));
            assertTrue(second.getMessage().contains("Cannot find deserializer"));
            assertFalse(containsNullPointerException(second));
        }
    }

    @Test
    void failedCyclicSerializationRollsBackAndRetriesWithoutNpe() {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            "micronaut.serde.serialization.disable-generated-serializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);

            SerdeException first = assertThrows(SerdeException.class,
                () -> mapper.writeValueAsString(new FailingSerCycleA(List.of(new FailingSerCycleB(List.of())), "x")));
            assertTrue(first.getMessage().contains("Cannot find serializer"));
            assertFalse(containsNullPointerException(first));

            SerdeException second = assertThrows(SerdeException.class,
                () -> mapper.writeValueAsString(new FailingSerCycleB(List.of(new FailingSerCycleA(List.of(), "x")))));
            assertTrue(second.getMessage().contains("Cannot find serializer"));
            assertFalse(containsNullPointerException(second));
        }
    }

    @Test
    void concurrentCyclicDocumentBoundPropagatesBeforePublicationForDeserialization() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            DocumentBoundGateSerde gate = context.getBean(DocumentBoundGateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<Boolean> first = executor.submit(() -> {
                    Deserializer.DecoderContext decoderContext = registry.newDecoderContext(null);
                    Argument<BoundDiamondA> type = Argument.of(BoundDiamondA.class);
                    decoderContext.findDeserializer(type).createSpecific(decoderContext, type);
                    return DocumentContextTracker.isDocumentBound(decoderContext);
                });
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach document-bound gate");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<Boolean> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    Deserializer.DecoderContext decoderContext = registry.newDecoderContext(null);
                    Argument<BoundDiamondC> type = Argument.of(BoundDiamondC.class);
                    decoderContext.findDeserializer(type).createSpecific(decoderContext, type);
                    return DocumentContextTracker.isDocumentBound(decoderContext);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                assertTrue(first.get(5, TimeUnit.SECONDS), "outer cyclic bean should be document-bound");
                assertTrue(second.get(5, TimeUnit.SECONDS), "transitive cyclic dependent should wait and observe document-bound state");
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentCyclicDocumentBoundPropagatesBeforePublicationForSerialization() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.serialization.disable-generated-serializer", true
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            DocumentBoundGateSerde gate = context.getBean(DocumentBoundGateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<Boolean> first = executor.submit(() -> {
                    Serializer.EncoderContext encoderContext = registry.newEncoderContext(null);
                    Argument<BoundDiamondA> type = Argument.of(BoundDiamondA.class);
                    encoderContext.findSerializer(type).createSpecific(encoderContext, type);
                    return DocumentContextTracker.isDocumentBound(encoderContext);
                });
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach document-bound gate");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<Boolean> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    Serializer.EncoderContext encoderContext = registry.newEncoderContext(null);
                    Argument<BoundDiamondC> type = Argument.of(BoundDiamondC.class);
                    encoderContext.findSerializer(type).createSpecific(encoderContext, type);
                    return DocumentContextTracker.isDocumentBound(encoderContext);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                assertTrue(first.get(5, TimeUnit.SECONDS), "outer cyclic bean should be document-bound");
                assertTrue(second.get(5, TimeUnit.SECONDS), "transitive cyclic dependent should wait and observe document-bound state");
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentColdDeserializationAcrossNestedRegistriesDoesNotPublishIncompleteCycle() throws Exception {
        String aJson = """
            {"b":{"a":null},"gate":"a-ok"}""";
        String bJson = """
            {"a":{"b":null,"gate":"b-ok"}}""";

        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper1 = context.getBean(ObjectMapper.class);
            SerdeRegistry reg1 = context.getBean(SerdeRegistry.class);
            SerdeRegistry reg2 = reg1.cloneWithConfiguration(null, null, null);
            ObjectMapper mapper2 = mapper1.cloneWithConfiguration(null, null, null);
            CrossRegistryBridge bridge = context.getBean(CrossRegistryBridge.class);
            bridge.bind(reg1, reg2);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<CrossRegA> first = executor.submit(() -> {
                    Deserializer.DecoderContext ctx1 = reg1.newDecoderContext(null);
                    Argument<CrossRegA> typeA = Argument.of(CrossRegA.class);
                    Deserializer<? extends CrossRegA> deserA = ctx1.findDeserializer(typeA).createSpecific(ctx1, typeA);
                    return deserA.deserialize(
                        JsonNodeDecoder.create(
                            mapper1.readValue(aJson, JsonNode.class),
                            LimitingStream.DEFAULT_LIMITS
                        ),
                        ctx1,
                        typeA
                    );
                });
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach gate in reg1 after reg2 finished CrossRegB");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<CrossRegB> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    Deserializer.DecoderContext ctx2 = reg2.newDecoderContext(null);
                    Argument<CrossRegB> typeB = Argument.of(CrossRegB.class);
                    Deserializer<? extends CrossRegB> deserB = ctx2.findDeserializer(typeB).createSpecific(ctx2, typeB);
                    return deserB.deserialize(
                        JsonNodeDecoder.create(
                            mapper2.readValue(bJson, JsonNode.class),
                            LimitingStream.DEFAULT_LIMITS
                        ),
                        ctx2,
                        typeB
                    );
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                CrossRegA firstResult = first.get(5, TimeUnit.SECONDS);
                CrossRegB secondResult = second.get(5, TimeUnit.SECONDS);

                assertEquals("a-ok", firstResult.gate().value());
                assertEquals("b-ok", secondResult.a().value().gate().value());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentColdSerializationAcrossNestedRegistriesDoesNotPublishIncompleteCycle() throws Exception {
        CrossRegA aValue = new CrossRegA(new CrossRegBRef(new CrossRegB(null)), new GateValue("a-ok"));
        CrossRegB bValue = new CrossRegB(new CrossRegARef(new CrossRegA(null, new GateValue("b-ok"))));

        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.serialization.disable-generated-serializer", true
        ))) {
            SerdeRegistry reg1 = context.getBean(SerdeRegistry.class);
            SerdeRegistry reg2 = reg1.cloneWithConfiguration(null, null, null);
            CrossRegistryBridge bridge = context.getBean(CrossRegistryBridge.class);
            bridge.bind(reg1, reg2);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<JsonNode> first = executor.submit(() -> {
                    Serializer.EncoderContext ctx1 = reg1.newEncoderContext(null);
                    Argument<CrossRegA> typeA = Argument.of(CrossRegA.class);
                    @SuppressWarnings("unchecked")
                    Serializer<CrossRegA> serA = (Serializer<CrossRegA>) ctx1.findSerializer(typeA).createSpecific(ctx1, typeA);
                    JsonNodeEncoder encoder = JsonNodeEncoder.create();
                    serA.serialize(encoder, ctx1, typeA, aValue);
                    return encoder.getCompletedValue();
                });
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "first thread should reach gate in reg1 after reg2 finished CrossRegB");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<JsonNode> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    Serializer.EncoderContext ctx2 = reg2.newEncoderContext(null);
                    Argument<CrossRegB> typeB = Argument.of(CrossRegB.class);
                    @SuppressWarnings("unchecked")
                    Serializer<CrossRegB> serB = (Serializer<CrossRegB>) ctx2.findSerializer(typeB).createSpecific(ctx2, typeB);
                    JsonNodeEncoder encoder = JsonNodeEncoder.create();
                    serB.serialize(encoder, ctx2, typeB, bValue);
                    return encoder.getCompletedValue();
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                JsonNode firstTree = first.get(5, TimeUnit.SECONDS);
                JsonNode secondTree = second.get(5, TimeUnit.SECONDS);

                assertEquals("a-ok", firstTree.get("gate").getStringValue());
                assertEquals("b-ok", secondTree.get("a").get("gate").getStringValue());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentOppositeOrderAcrossNestedRegistriesDoesNotDeadlock() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            SerdeRegistry reg1 = context.getBean(SerdeRegistry.class);
            SerdeRegistry reg2 = reg1.cloneWithConfiguration(null, null, null);
            DeadlockBridge bridge = context.getBean(DeadlockBridge.class);
            bridge.bind(reg1, reg2);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<Deserializer<? extends DeadlockA>> f1 = executor.submit(() -> {
                    Deserializer.DecoderContext ctx1 = reg1.newDecoderContext(null);
                    Argument<DeadlockA> typeA = Argument.of(DeadlockA.class);
                    return ctx1.findDeserializer(typeA).createSpecific(ctx1, typeA);
                });
                Future<Deserializer<? extends DeadlockB>> f2 = executor.submit(() -> {
                    Deserializer.DecoderContext ctx2 = reg2.newDecoderContext(null);
                    Argument<DeadlockB> typeB = Argument.of(DeadlockB.class);
                    return ctx2.findDeserializer(typeB).createSpecific(ctx2, typeB);
                });

                assertNotNull(f1.get(5, TimeUnit.SECONDS));
                assertNotNull(f2.get(5, TimeUnit.SECONDS));
            } finally {
                executor.shutdownNow();
            }
        }
    }

    @Test
    void customSerdeWaitingOnWorkerThreadUsingIndependentRegistryDoesNotDeadlock() throws Exception {
        try (ApplicationContext context1 = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ));
             ApplicationContext context2 = ApplicationContext.run(Map.of(
                 "micronaut.serde.deserialization.disable-generated-deserializer", true
             ))) {
            ObjectMapper mapper1 = context1.getBean(ObjectMapper.class);
            ObjectMapper mapper2 = context2.getBean(ObjectMapper.class);
            AsyncWorkerValueSerde workerSerde = context1.getBean(AsyncWorkerValueSerde.class);
            workerSerde.bindIndependentMapper(mapper2);

            AsyncWorkerOuter result = mapper1.readValue("{\"value\":\"from-outer\"}", AsyncWorkerOuter.class);
            assertEquals("from-outer:worker-ok", result.value().value());
        }
    }

    @Test
    void customSerdeSynchronouslyInitializingIndependentTypeThenWaitingOnWorkerDoesNotDeadlock() throws Exception {
        try (ApplicationContext context1 = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ));
             ApplicationContext context2 = ApplicationContext.run(Map.of(
                 "micronaut.serde.deserialization.disable-generated-deserializer", true
             ))) {
            ObjectMapper mapper1 = context1.getBean(ObjectMapper.class);
            ObjectMapper mapper2 = context2.getBean(ObjectMapper.class);
            SyncThenAsyncWorkerSerde workerSerde = context1.getBean(SyncThenAsyncWorkerSerde.class);
            workerSerde.bindIndependentMapper(mapper2);

            SyncThenAsyncWorkerOuter result = mapper1.readValue("{\"value\":\"from-outer\"}", SyncThenAsyncWorkerOuter.class);
            assertEquals("from-outer:sync-ok:worker-ok", result.value().value());
        }
    }

    @Test
    void customSerdeSynchronouslyInitializingSelfContainedCycleThenWaitingOnWorkerDoesNotDeadlock() throws Exception {
        try (ApplicationContext context1 = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ));
             ApplicationContext context2 = ApplicationContext.run(Map.of(
                 "micronaut.serde.deserialization.disable-generated-deserializer", true
             ))) {
            ObjectMapper mapper1 = context1.getBean(ObjectMapper.class);
            ObjectMapper mapper2 = context2.getBean(ObjectMapper.class);
            NestedCycleWorkerSerde workerSerde = context1.getBean(NestedCycleWorkerSerde.class);
            workerSerde.bindIndependentMapper(mapper2);

            NestedCycleWorkerOuter result = mapper1.readValue("{\"value\":\"from-outer\"}", NestedCycleWorkerOuter.class);
            assertEquals("from-outer:sync-cycle:worker-cycle", result.value().value());
        }
    }

    @Test
    void customSerdeReadingPreclaimedSubtypeThenWaitingOnWorkerDoesNotDeadlock() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);

            PreclaimedParent parentResult = mapper.readValue(
                "{\"type\":\"leaf\",\"trigger\":\"from-parent\",\"leafValue\":\"direct\"}",
                PreclaimedParent.class
            );
            PreclaimedLeafA leafA = assertInstanceOf(PreclaimedLeafA.class, parentResult);
            assertEquals("direct", leafA.getLeafValue());
            assertEquals("from-parent:sync-leaf:worker-leaf", leafA.getTrigger().value());

            SiblingParent siblingResult = mapper.readValue(
                "{\"type\":\"b\",\"val\":\"from-sibling\"}",
                SiblingParent.class
            );
            SiblingLeafB leafB = assertInstanceOf(SiblingLeafB.class, siblingResult);
            assertEquals("from-sibling:sync-a:worker-a", leafB.val().value());
        }
    }

    @Test
    void customSerdeReadingNestedBeanWithSharedPreclaimedUnwrappedChildThenWaitingOnWorkerDoesNotDeadlock() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);

            SharedUnwrappedOuter result = mapper.readValue(
                "{\"childValue\":\"outer-child\",\"trigger\":\"from-outer\"}",
                SharedUnwrappedOuter.class
            );
            assertEquals("outer-child", result.child().childValue());
            assertEquals("from-outer:sync-child/sync-nested:worker-child/worker-nested", result.trigger().value());
        }
    }

    @Test
    void caughtFailureWhileInitializingAdoptedStructuralSubtypePreservesParentClaim() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            PreclaimedRetryTriggerSerde triggerSerde = context.getBean(PreclaimedRetryTriggerSerde.class);
            RollbackEdgeFlakySerde flakySerde = context.getBean(RollbackEdgeFlakySerde.class);

            PreclaimedRetryParent result = mapper.readValue(
                "{\"type\":\"flaky\",\"flaky\":\"recovered\"}",
                PreclaimedRetryParent.class
            );
            PreclaimedRetryLeaf leaf = assertInstanceOf(PreclaimedRetryLeaf.class, result);
            assertEquals("recovered", leaf.getFlaky().value());
            Throwable caught = triggerSerde.caughtFailure();
            assertNotNull(caught, "first adopted subtype initialization attempt should have failed");
            assertTrue(containsMessage(caught, "Transient nested standalone failure"),
                "caught failure should contain transient subtype initialization error, got: " + caught);
            assertEquals(2, flakySerde.createSpecificCalls(),
                "flaky property deserializer should run once for the rolled-back attempt and once for parent recovery");

            PreclaimedRetryLeaf directLeaf = mapper.readValue(
                "{\"flaky\":\"direct\"}",
                PreclaimedRetryLeaf.class
            );
            assertEquals("direct", directLeaf.getFlaky().value());
            assertEquals(2, flakySerde.createSpecificCalls(),
                "direct subtype lookup after parent recovery must reuse the preserved registry claim without re-initializing");
        }
    }

    @Test
    void transitiveDependentOnUnpublishedCycleDoesNotPublishEarly() throws Exception {
        String jsonA = """
            {"b":[],"c":[],"gate":"a-ok"}""";
        String jsonC = """
            {"b":[{"a":[{"b":[],"c":[],"gate":"c-ok"}]}]}""";

        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<TransitiveA> first = executor.submit(() -> mapper.readValue(jsonA, TransitiveA.class));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS),
                    "first thread should reach GateSerde after TransitiveB and TransitiveC finish locally");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<TransitiveC> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.readValue(jsonC, TransitiveC.class);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                assertFalse(second.isDone(),
                    "TransitiveC depends transitively on unfinished TransitiveA via TransitiveB and must not publish early");

                gate.releaseFirst();

                TransitiveA firstResult = first.get(5, TimeUnit.SECONDS);
                TransitiveC secondResult = second.get(5, TimeUnit.SECONDS);

                assertEquals("a-ok", firstResult.gate().value());
                assertEquals("c-ok", secondResult.b().get(0).a().get(0).gate().value());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void earlyPublicationPropagatesLateDocumentBindingToEnclosingBeanAcrossSeparateContext() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            DocumentBoundGateSerde boundGate = context.getBean(DocumentBoundGateSerde.class);
            boundGate.releaseFirst();

            Deserializer.DecoderContext initCtx = registry.newDecoderContext(null);
            Argument<SeparateCtxOuter> outerArg = Argument.of(SeparateCtxOuter.class);
            Deserializer<? extends SeparateCtxOuter> outerDeser = initCtx.findDeserializer(outerArg).createSpecific(initCtx, outerArg);
            assertNotNull(outerDeser);

            Deserializer.DecoderContext checkCtx = registry.newDecoderContext(null);
            checkCtx.findDeserializer(outerArg).createSpecific(checkCtx, outerArg);
            assertTrue(DocumentContextTracker.documentBindings(checkCtx) > 0,
                "enclosing bean must inherit late document binding from early-published nested cycle across a separate context");
        }
    }

    @Test
    void enclosingBeanRetryAfterEarlyPublishedCyclePreservesDocumentBindingAcrossSeparateContext() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            DocumentBoundGateSerde boundGate = context.getBean(DocumentBoundGateSerde.class);
            boundGate.releaseFirst();

            Argument<SeparateCtxRetryOuter> outerArg = Argument.of(SeparateCtxRetryOuter.class);
            Deserializer.DecoderContext firstAttemptCtx = registry.newDecoderContext(null);
            assertThrows(SerdeException.class,
                () -> firstAttemptCtx.findDeserializer(outerArg).createSpecific(firstAttemptCtx, outerArg));

            Deserializer.DecoderContext retryCtx = registry.newDecoderContext(null);
            Deserializer<? extends SeparateCtxRetryOuter> outerDeser =
                retryCtx.findDeserializer(outerArg).createSpecific(retryCtx, outerArg);
            assertNotNull(outerDeser);

            Deserializer.DecoderContext checkCtx = registry.newDecoderContext(null);
            checkCtx.findDeserializer(outerArg).createSpecific(checkCtx, outerArg);
            assertTrue(DocumentContextTracker.documentBindings(checkCtx) > 0,
                "retried enclosing bean must preserve document binding when reusing an early-published cycle across a separate context");
        }
    }

    @Test
    void nestedRollbackWakesWorkerWaitingOnEvictedClaim() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            PauseThenFailOnceSerde evictableSerde = context.getBean(PauseThenFailOnceSerde.class);
            CatchAndDelegateSerde outerSerde = context.getBean(CatchAndDelegateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<RollbackWakeOuter> outerCall = executor.submit(() -> mapper.readValue("{\"value\":\"outer\"}", RollbackWakeOuter.class));
                assertTrue(evictableSerde.awaitFirstAttemptEntered(5, TimeUnit.SECONDS),
                    "outer thread should claim EvictableTarget before failing");

                CountDownLatch workerStarted = new CountDownLatch(1);
                AtomicReference<Thread> workerThread = new AtomicReference<>();
                Future<EvictableTarget> workerCall = executor.submit(() -> {
                    workerThread.set(Thread.currentThread());
                    workerStarted.countDown();
                    return mapper.readValue("{\"val\":\"recovered\"}", EvictableTarget.class);
                });
                assertTrue(workerStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(workerCall, workerThread);
                assertFalse(workerCall.isDone(), "worker should be blocked on the outer wave's EvictableTarget claim");
                outerSerde.bindWorkerFuture(workerCall);
                evictableSerde.allowFirstAttemptToFail();

                RollbackWakeOuter outerResult = outerCall.get(5, TimeUnit.SECONDS);
                EvictableTarget workerResult = workerCall.get(5, TimeUnit.SECONDS);

                assertEquals("outer:recovered", outerResult.value().value());
                assertEquals("recovered", workerResult.val().value());
            } finally {
                evictableSerde.allowFirstAttemptToFail();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void concurrentStandaloneParentAndChildInitializationCoordinatesOwnership() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            SerdeIntrospections introspections = context.getBean(SerdeIntrospections.class);
            DeserializationConfiguration config = context.getBean(DeserializationConfiguration.class);
            ObjectDeserializer objectDeserializer = context.getBean(ObjectDeserializer.class);
            GateSerde gate = context.getBean(GateSerde.class);

            Deserializer.DecoderContext setupContext = registry.newDecoderContext(null);
            BeanIntrospection<DeductionNode> parentIntrospection = introspections.getDeserializableIntrospection(Argument.of(DeductionNode.class));
            DeserBean<DeductionNode> parentBean = new DeserBean<>(config, Map.of(), parentIntrospection, setupContext, objectDeserializer, null);
            @SuppressWarnings("unchecked")
            DeserBean<DeductionFilterNode> childBean = (DeserBean<DeductionFilterNode>) parentBean.subtypeInfo.subtypes()
                .get(DeductionFilterNode.class.getName())
                .deserBean();
            assertNotNull(childBean);
            assertFalse(childBean.isPublished());

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<Void> childInit = executor.submit(() -> {
                    childBean.initialize(new ReentrantLock(), registry.newDecoderContext(null));
                    return null;
                });
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS), "child standalone init should reach gate");

                CountDownLatch parentStarted = new CountDownLatch(1);
                AtomicReference<Thread> parentThread = new AtomicReference<>();
                Future<Void> parentInit = executor.submit(() -> {
                    parentThread.set(Thread.currentThread());
                    parentStarted.countDown();
                    parentBean.initialize(new ReentrantLock(), registry.newDecoderContext(null));
                    return null;
                });
                assertTrue(parentStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(parentInit, parentThread);
                assertFalse(parentInit.isDone(), "parent standalone init should wait for child's owning wave");
                assertFalse(parentBean.isPublished(), "parent standalone bean must not publish while child is still initializing");

                gate.releaseFirst();
                childInit.get(5, TimeUnit.SECONDS);
                parentInit.get(5, TimeUnit.SECONDS);

                assertTrue(childBean.isPublished());
                assertTrue(parentBean.isPublished());
                assertNotNull(childBean.creatorParams.getProperties().get(0).deserializer);
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void rolledBackNestedStandaloneBeanDoesNotRetainCycleDependencyOnSurvivingAncestor() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            SerdeIntrospections introspections = context.getBean(SerdeIntrospections.class);
            DeserializationConfiguration config = context.getBean(DeserializationConfiguration.class);
            ObjectDeserializer objectDeserializer = context.getBean(ObjectDeserializer.class);
            DocumentBoundGateSerde boundGate = context.getBean(DocumentBoundGateSerde.class);
            boundGate.releaseFirst();
            RollbackEdgeOuterSerde outerSerde = context.getBean(RollbackEdgeOuterSerde.class);
            RollbackEdgeLinkSerde linkSerde = context.getBean(RollbackEdgeLinkSerde.class);

            Deserializer.DecoderContext setupContext = registry.newDecoderContext(null);
            BeanIntrospection<RollbackEdgeInner> innerIntrospection = introspections.getDeserializableIntrospection(Argument.of(RollbackEdgeInner.class));
            DeserBean<RollbackEdgeInner> standaloneInner = new DeserBean<>(config, Map.of(), innerIntrospection, setupContext, objectDeserializer, null);
            outerSerde.bindStandaloneInner(standaloneInner);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<RollbackEdgeOuter> outerCall = executor.submit(() ->
                    mapper.readValue("{\"val\":\"outer\",\"bound\":\"doc\"}", RollbackEdgeOuter.class));
                assertTrue(outerSerde.awaitNestedRollbackDone(5, TimeUnit.SECONDS),
                    "outer wave should catch and roll back nested standalone bean failure");

                Future<Void> workerCall = executor.submit(() -> {
                    standaloneInner.initialize(new ReentrantLock(), registry.newDecoderContext(null));
                    return null;
                });
                assertTrue(linkSerde.awaitWorkerEntered(5, TimeUnit.SECONDS),
                    "second thread should claim rolled-back standalone bean while outer wave is still active");

                outerSerde.allowOuterToPublish();
                RollbackEdgeOuter outerResult = outerCall.get(5, TimeUnit.SECONDS);
                assertEquals("outer", outerResult.val().value());
                assertEquals("doc", outerResult.bound().value());
                Deserializer.DecoderContext outerCheckCtx = registry.newDecoderContext(null);
                Argument<RollbackEdgeOuter> outerArg = Argument.of(RollbackEdgeOuter.class);
                outerCheckCtx.findDeserializer(outerArg).createSpecific(outerCheckCtx, outerArg);
                assertTrue(DocumentContextTracker.documentBindings(outerCheckCtx) > 0,
                    "surviving outer ancestor must be document-bound when published");
                assertFalse(standaloneInner.isDocumentBound(),
                    "publishing surviving ancestor must not mark rolled-back standalone bean document-bound while owned by another wave");

                linkSerde.releaseWorker();
                workerCall.get(5, TimeUnit.SECONDS);

                assertTrue(standaloneInner.isPublished());
                assertFalse(standaloneInner.isDocumentBound(),
                    "standalone retry that does not depend on the document-bound ancestor must remain non-document-bound");
            } finally {
                outerSerde.allowOuterToPublish();
                linkSerde.releaseWorker();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void standaloneDeserBeanRetryRecomputesDirectDecodingAndMergeDeserializerState() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            SerdeIntrospections introspections = context.getBean(SerdeIntrospections.class);
            DeserializationConfiguration config = context.getBean(DeserializationConfiguration.class);
            ObjectDeserializer objectDeserializer = context.getBean(ObjectDeserializer.class);

            Deserializer.DecoderContext realContext = registry.newDecoderContext(null);
            BeanIntrospection<RetryDerivedStateBean> introspection =
                introspections.getDeserializableIntrospection(Argument.of(RetryDerivedStateBean.class));
            DeserBean<RetryDerivedStateBean> standaloneBean =
                new DeserBean<>(config, Map.of(), introspection, realContext, objectDeserializer, null);

            Deserializer<MergeBox> nonUpdatingBoxDeserializer = (decoder, decoderContext, type) -> {
                decoder.skipValue();
                return new MergeBox("replaced");
            };
            Deserializer.DecoderContext firstAttemptContext = wrapDecoderContext(realContext, Map.of(
                MergeBox.class, nonUpdatingBoxDeserializer
            ));

            assertThrows(SerdeException.class, () -> standaloneBean.initialize(new ReentrantLock(), firstAttemptContext));
            assertFalse(standaloneBean.isPublished());

            DeserBean.DerProperty<RetryDerivedStateBean, Object> textProp = findInjectProperty(standaloneBean, "text");
            DeserBean.DerProperty<RetryDerivedStateBean, Object> boxProp = findInjectProperty(standaloneBean, "box");
            assertNotNull(textProp.deserializer, "first attempt should have initialized text before failing on flaky");
            assertNotNull(boxProp.mergeDeserializer, "first attempt should have populated mergeDeserializer for non-updating MergeBox deserializer");

            Deserializer<String> customStringDeserializer = (decoder, decoderContext, type) -> "custom:" + decoder.decodeString();
            UpdatingDeserializer<MergeBox> customUpdatingBoxDeserializer = new UpdatingDeserializer<>() {
                @Override
                public void deserializeInto(Decoder decoder, DecoderContext decoderContext, Argument<? super MergeBox> type, MergeBox value) throws IOException {
                    decoder.skipValue();
                    value.setValue(value.getValue() + "+custom-updated");
                }

                @Override
                public MergeBox deserialize(Decoder decoder, DecoderContext decoderContext, Argument<? super MergeBox> type) throws IOException {
                    decoder.skipValue();
                    return new MergeBox("fresh");
                }
            };
            Deserializer.DecoderContext retryContext = wrapDecoderContext(realContext, Map.of(
                String.class, customStringDeserializer,
                MergeBox.class, customUpdatingBoxDeserializer
            ));

            standaloneBean.initialize(new ReentrantLock(), retryContext);
            assertTrue(standaloneBean.isPublished());
            assertNull(boxProp.mergeDeserializer, "retry with UpdatingDeserializer must clear stale mergeDeserializer");

            RetryDerivedStateBean target = new RetryDerivedStateBean();
            target.setBox(new MergeBox("init"));

            textProp.deserializeAndSetSimplePropertyValue(
                JsonNodeDecoder.create(JsonNode.createStringNode("hello"), LimitingStream.DEFAULT_LIMITS),
                realContext,
                target
            );
            assertEquals("custom:hello", target.getText(),
                "retry with custom String deserializer must clear stale direct decoding flags");

            boxProp.deserializeAndSetPropertyValue(
                JsonNodeDecoder.create(JsonNode.createObjectNode(Map.of("value", JsonNode.createStringNode("ignored"))), LimitingStream.DEFAULT_LIMITS),
                realContext,
                target
            );
            assertEquals("init+custom-updated", target.getBox().getValue(),
                "retry with custom UpdatingDeserializer must not be overridden by stale mergeDeserializer");
        }
    }

    @Test
    void caughtPolymorphicFailureInsideWaveEvictsSubtreeAndAllowsCleanRetry() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);

            RetryOuter goodResult = mapper.readValue("{\"node\":{\"good\":\"ok\"}}", RetryOuter.class);
            RetryOuter flakyResult = mapper.readValue("{\"node\":{\"flaky\":\"recovered\"}}", RetryOuter.class);

            assertEquals("ok", assertInstanceOf(RetryGoodChild.class, goodResult.node().value()).good());
            assertEquals("recovered", assertInstanceOf(RetryFlakyChild.class, flakyResult.node().value()).flaky().value());
        }
    }

    @Test
    void setupExceptionInContextDoesNotLeaveDeserBeanStuckInitializing() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            SerdeIntrospections introspections = context.getBean(SerdeIntrospections.class);
            DeserializationConfiguration config = context.getBean(DeserializationConfiguration.class);
            ObjectDeserializer objectDeserializer = context.getBean(ObjectDeserializer.class);

            Deserializer.DecoderContext realContext = registry.newDecoderContext(null);
            BeanIntrospection<SimpleBox> introspection = introspections.getDeserializableIntrospection(Argument.of(SimpleBox.class));
            DeserBean<SimpleBox> deserBean = new DeserBean<>(config, Map.of(), introspection, realContext, objectDeserializer, null);

            Deserializer.DecoderContext throwOnceContext = throwOnceOnWithFeatures(Deserializer.DecoderContext.class, realContext);

            assertThrows(IllegalStateException.class, () -> deserBean.initialize(new ReentrantLock(), throwOnceContext));

            deserBean.initialize(new ReentrantLock(), realContext);
            assertTrue(deserBean.isPublished());
            assertNotNull(deserBean.creatorParams.getProperties().get(0).deserializer);
        }
    }

    @Test
    void subtypeFirstInitializationPropagatesDocumentBindingToSupertype() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            DocumentBoundGateSerde gate = context.getBean(DocumentBoundGateSerde.class);
            gate.releaseFirst();

            Deserializer.DecoderContext subtypeContext = registry.newDecoderContext(null);
            Argument<BoundSub> subType = Argument.of(BoundSub.class);
            subtypeContext.findDeserializer(subType).createSpecific(subtypeContext, subType);
            assertTrue(DocumentContextTracker.isDocumentBound(subtypeContext), "subtype lookup should be document-bound");

            Deserializer.DecoderContext supertypeContext = registry.newDecoderContext(null);
            Argument<BoundSuper> superType = Argument.of(BoundSuper.class);
            supertypeContext.findDeserializer(superType).createSpecific(supertypeContext, superType);
            assertTrue(DocumentContextTracker.isDocumentBound(supertypeContext),
                "cached supertype lookup after subtype-first initialization must remain document-bound");
        }
    }

    @Test
    void nestedMapperReadDuringActiveWaveDoesNotPublishIncompleteCycleToMapperCache() throws Exception {
        String aJson = """
            {"nested":"a-nested","gate":"a-ok"}""";
        String bJson = """
            {"owners":[{"nested":"b-nested","gate":"b-ok"}]}""";

        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<MapperCycleA> first = executor.submit(() -> mapper.readValue(aJson, MapperCycleA.class));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS),
                    "first thread should reach gate after nested mapper.readValue(MapperCycleB)");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<MapperCycleB> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.readValue(bJson, MapperCycleB.class);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                MapperCycleA firstResult = first.get(5, TimeUnit.SECONDS);
                MapperCycleB secondResult = second.get(5, TimeUnit.SECONDS);

                assertEquals("a-ok", firstResult.gate().value());
                assertEquals("b-ok", secondResult.owners().get(0).gate().value());
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void nestedMapperWriteDuringActiveWaveDoesNotPublishIncompleteCycleToMapperCache() throws Exception {
        MapperCycleA aValue = new MapperCycleA(new NestedMapperValue("a-nested"), new GateValue("a-ok"));
        MapperCycleB bValue = new MapperCycleB(List.of(new MapperCycleA(new NestedMapperValue("b-nested"), new GateValue("b-ok"))));

        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.serialization.disable-generated-serializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            GateSerde gate = context.getBean(GateSerde.class);

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<String> first = executor.submit(() -> mapper.writeValueAsString(aValue));
                assertTrue(gate.awaitFirstEntered(5, TimeUnit.SECONDS),
                    "first thread should reach gate after nested mapper.writeValueAsString(MapperCycleB)");

                CountDownLatch secondStarted = new CountDownLatch(1);
                AtomicReference<Thread> secondThread = new AtomicReference<>();
                Future<String> second = executor.submit(() -> {
                    secondThread.set(Thread.currentThread());
                    secondStarted.countDown();
                    return mapper.writeValueAsString(bValue);
                });
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

                awaitBlockedOnInitializationOrDone(second, secondThread);
                gate.releaseFirst();

                assertEquals("{\"nested\":\"a-nested\",\"gate\":\"a-ok\"}", first.get(5, TimeUnit.SECONDS));
                assertEquals("{\"owners\":[{\"nested\":\"b-nested\",\"gate\":\"b-ok\"}]}", second.get(5, TimeUnit.SECONDS));
            } finally {
                gate.releaseFirst();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void failedOuterWaveAfterNestedMapperReadDoesNotLeaveStaleEntryInMapperCache() {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE,
            "micronaut.serde.deserialization.disable-generated-deserializer", true
        ))) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);

            SerdeException first = assertThrows(SerdeException.class,
                () -> mapper.readValue("{\"nested\":\"x\",\"broken\":\"y\"}", FailingMapperCycleA.class));
            assertTrue(first.getMessage().contains("Cannot find deserializer"));
            assertFalse(containsNullPointerException(first));

            SerdeException second = assertThrows(SerdeException.class,
                () -> mapper.readValue("{\"owners\":[{\"nested\":\"x\",\"broken\":\"y\"}]}", FailingMapperCycleB.class));
            assertTrue(second.getMessage().contains("Cannot find deserializer"));
            assertFalse(containsNullPointerException(second));
        }
    }

    @Test
    void selfRecursivePolymorphicSupertypeConstructsDeserBeanOnlyOnce() throws Exception {
        try (ApplicationContext context = ApplicationContext.run(Map.of(
            ENABLED_PROPERTY, StringUtils.TRUE
        ))) {
            SerdeRegistry registry = context.getBean(SerdeRegistry.class);
            SerdeIntrospections delegateIntrospections = context.getBean(SerdeIntrospections.class);
            GateSerde gate = context.getBean(GateSerde.class);
            gate.releaseFirst();

            AtomicInteger supertypeConstructions = new AtomicInteger();
            SerdeIntrospections countingIntrospections = (SerdeIntrospections) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{SerdeIntrospections.class},
                (proxy, method, args) -> {
                    if ("getDeserializableIntrospection".equals(method.getName())
                        && args != null
                        && args.length == 1
                        && args[0] instanceof Argument<?> arg
                        && arg.getType() == DeductionNode.class) {
                        supertypeConstructions.incrementAndGet();
                    }
                    try {
                        return method.invoke(delegateIntrospections, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }
            );
            SerdeRegistry countingRegistry = registry.cloneWithConfiguration(null, null, null, countingIntrospections);
            Deserializer.DecoderContext decoderContext = countingRegistry.newDecoderContext(null);
            Argument<DeductionNode> nodeArg = Argument.of(DeductionNode.class);

            Deserializer<? extends DeductionNode> deserializer = decoderContext.findDeserializer(nodeArg).createSpecific(decoderContext, nodeArg);
            assertNotNull(deserializer);
            assertEquals(1, supertypeConstructions.get(), "self-recursive polymorphic supertype should be constructed only once");
        }
    }

    @SuppressWarnings("unchecked")
    private static Deserializer.DecoderContext wrapDecoderContext(Deserializer.DecoderContext delegate,
                                                                  Map<Class<?>, Deserializer<?>> overrides) {
        return (Deserializer.DecoderContext) Proxy.newProxyInstance(
            ConcurrentCyclicDeserBeanInitTest.class.getClassLoader(),
            new Class<?>[]{Deserializer.DecoderContext.class, DocumentContextTracker.class},
            (proxy, method, args) -> {
                if ("findDeserializer".equals(method.getName())
                    && args != null
                    && args.length == 1
                    && args[0] instanceof Argument<?> arg) {
                    Deserializer<?> override = overrides.get(arg.getType());
                    if (override != null) {
                        return override;
                    }
                }
                try {
                    Object result = method.invoke(delegate, args);
                    if (result instanceof Deserializer.DecoderContext returned) {
                        return returned == delegate ? proxy : wrapDecoderContext(returned, overrides);
                    }
                    return result;
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            }
        );
    }

    private static <T> DeserBean.DerProperty<T, Object> findInjectProperty(DeserBean<T> deserBean, String name) {
        assertNotNull(deserBean.injectProperties);
        for (DeserBean.DerProperty<T, Object> property : deserBean.injectProperties.getProperties()) {
            if (name.equals(property.argument.getName())) {
                return property;
            }
        }
        return fail("Missing inject property: " + name);
    }

    @SuppressWarnings("unchecked")
    private static <T> T throwOnceOnWithFeatures(Class<T> iface, T delegate) {
        AtomicBoolean failedOnce = new AtomicBoolean(false);
        return (T) Proxy.newProxyInstance(
            ConcurrentCyclicDeserBeanInitTest.class.getClassLoader(),
            new Class<?>[]{iface, DocumentContextTracker.class},
            (proxy, method, args) -> {
                if ("withFeatures".equals(method.getName()) && failedOnce.compareAndSet(false, true)) {
                    throw new IllegalStateException("Simulated setup failure in withFeatures");
                }
                try {
                    return method.invoke(delegate, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            }
        );
    }

    private static boolean containsNullPointerException(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof NullPointerException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean containsMessage(Throwable throwable, String expectedSubstring) {
        Throwable current = throwable;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains(expectedSubstring)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static void awaitBlockedOnInitializationOrDone(Future<?> future, AtomicReference<Thread> threadRef) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (future.isDone()) {
                return;
            }
            Thread thread = threadRef.get();
            if (thread != null && isWaitingOnBeanInitializationLock(thread)) {
                return;
            }
            Thread.sleep(5);
        }
        Thread thread = threadRef.get();
        fail("Timed out waiting for second thread to reach bean initialization contention point; state="
            + (thread == null ? "unstarted" : thread.getState() + " stack=" + Arrays.toString(thread.getStackTrace())));
    }

    private static boolean isWaitingOnBeanInitializationLock(Thread thread) {
        Thread.State state = thread.getState();
        if (state != Thread.State.WAITING && state != Thread.State.TIMED_WAITING && state != Thread.State.BLOCKED) {
            return false;
        }
        for (StackTraceElement frame : thread.getStackTrace()) {
            if (frame.getClassName().equals(BeanInitializations.class.getName())
                && frame.getMethodName().equals("awaitWave")) {
                return true;
            }
        }
        return false;
    }

    public record GateValue(String value) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class GateSerde implements Deserializer<GateValue>, Serializer<GateValue> {

        private final AtomicBoolean pauseNext = new AtomicBoolean(true);
        private final CountDownLatch firstEntered = new CountDownLatch(1);
        private final CountDownLatch releaseFirst = new CountDownLatch(1);

        boolean awaitFirstEntered(long timeout, TimeUnit unit) throws InterruptedException {
            return firstEntered.await(timeout, unit);
        }

        void releaseFirst() {
            releaseFirst.countDown();
        }

        private void pauseIfFirst() throws SerdeException {
            if (pauseNext.compareAndSet(true, false)) {
                firstEntered.countDown();
                try {
                    if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                        throw new SerdeException("Timed out waiting to release first thread");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SerdeException("Interrupted while waiting in GateSerde", e);
                }
            }
        }

        @Override
        public Deserializer<GateValue> createSpecific(DecoderContext context, Argument<? super GateValue> type) throws SerdeException {
            pauseIfFirst();
            return this;
        }

        @Override
        public Serializer<GateValue> createSpecific(EncoderContext context, Argument<? extends GateValue> type) throws SerdeException {
            pauseIfFirst();
            return this;
        }

        @Override
        public GateValue deserialize(Decoder decoder, DecoderContext context, Argument<? super GateValue> type) throws IOException {
            return new GateValue(decoder.decodeString());
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends GateValue> type, GateValue value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    @Serdeable
    @JsonTypeInfo(use = JsonTypeInfo.Id.DEDUCTION)
    @JsonSubTypes({
        @JsonSubTypes.Type(value = DeductionLeafNode.class),
        @JsonSubTypes.Type(value = DeductionFilterNode.class)
    })
    public sealed interface DeductionNode permits DeductionLeafNode, DeductionFilterNode {
    }

    @Serdeable
    public record DeductionLeafNode(String symbol) implements DeductionNode {
    }

    @Serdeable
    public record DeductionFilterNode(@JsonProperty("filter") DeductionFilterSpec filter) implements DeductionNode {
    }

    @Serdeable
    public record DeductionFilterSpec(
        List<DeductionNode> candidates,
        @Serdeable.Deserializable(using = GateSerde.class) GateValue gate
    ) {
    }

    @Serdeable
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = NamedLeafNode.class, name = "leaf"),
        @JsonSubTypes.Type(value = NamedFilterNode.class, name = "filter")
    })
    public sealed interface NamedNode permits NamedLeafNode, NamedFilterNode {
    }

    @Serdeable
    public record NamedLeafNode(String symbol) implements NamedNode {
    }

    @Serdeable
    public record NamedFilterNode(@JsonProperty("filter") NamedFilterSpec filter) implements NamedNode {
    }

    @Serdeable
    public record NamedFilterSpec(
        List<NamedNode> candidates,
        @Serdeable.Deserializable(using = GateSerde.class) GateValue gate
    ) {
    }

    @Serdeable
    public record CycleA(
        List<CycleB> items,
        @Serdeable.Deserializable(using = GateSerde.class)
        @Serdeable.Serializable(using = GateSerde.class)
        GateValue gate
    ) {
    }

    @Serdeable
    public record CycleB(List<CycleA> owners) {
    }

    @Serdeable
    public record FailingCycleA(
        List<FailingCycleB> items,
        @Serdeable.Deserializable(using = MissingDeserializer.class) String broken
    ) {
    }

    @Serdeable
    public record FailingCycleB(List<FailingCycleA> owners) {
    }

    abstract static class MissingDeserializer implements Deserializer<String> {
    }

    @Serdeable
    public record FailingSerCycleA(
        List<FailingSerCycleB> items,
        @Serdeable.Serializable(using = MissingSerializer.class) String broken
    ) {
    }

    @Serdeable
    public record FailingSerCycleB(List<FailingSerCycleA> owners) {
    }

    abstract static class MissingSerializer implements Serializer<String> {
    }

    public record BoundToken(String value) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class DocumentBoundGateSerde implements Deserializer<BoundToken>, Serializer<BoundToken> {

        private final AtomicBoolean pauseNext = new AtomicBoolean(true);
        private final CountDownLatch firstEntered = new CountDownLatch(1);
        private final CountDownLatch releaseFirst = new CountDownLatch(1);

        boolean awaitFirstEntered(long timeout, TimeUnit unit) throws InterruptedException {
            return firstEntered.await(timeout, unit);
        }

        void releaseFirst() {
            releaseFirst.countDown();
        }

        private void pauseIfFirst() throws SerdeException {
            if (pauseNext.compareAndSet(true, false)) {
                firstEntered.countDown();
                try {
                    if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                        throw new SerdeException("Timed out waiting to release first thread");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SerdeException("Interrupted while waiting in DocumentBoundGateSerde", e);
                }
            }
        }

        @Override
        public Deserializer<BoundToken> createSpecific(DecoderContext context, Argument<? super BoundToken> type) throws SerdeException {
            pauseIfFirst();
            DocumentContextTracker.markDocumentBound(context);
            return this;
        }

        @Override
        public Serializer<BoundToken> createSpecific(EncoderContext context, Argument<? extends BoundToken> type) throws SerdeException {
            pauseIfFirst();
            DocumentContextTracker.markDocumentBound(context);
            return this;
        }

        @Override
        public BoundToken deserialize(Decoder decoder, DecoderContext context, Argument<? super BoundToken> type) throws IOException {
            return new BoundToken(decoder.decodeString());
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends BoundToken> type, BoundToken value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    @Serdeable
    public record BoundDiamondA(
        List<BoundDiamondB> bs,
        List<BoundDiamondC> cs,
        @Serdeable.Deserializable(using = DocumentBoundGateSerde.class)
        @Serdeable.Serializable(using = DocumentBoundGateSerde.class)
        BoundToken token
    ) {
    }

    @Serdeable
    public record BoundDiamondB(List<BoundDiamondA> as) {
    }

    @Serdeable
    public record BoundDiamondC(List<BoundDiamondB> bs) {
    }

    @Serdeable
    public record SimpleBox(String value) {
    }

    public record CrossRegBRef(@Nullable CrossRegB value) {
    }

    public record CrossRegARef(@Nullable CrossRegA value) {
    }

    @Serdeable
    public record CrossRegA(
        @Nullable
        @Serdeable.Deserializable(using = CrossRegBRefSerde.class)
        @Serdeable.Serializable(using = CrossRegBRefSerde.class)
        CrossRegBRef b,
        @Serdeable.Deserializable(using = GateSerde.class)
        @Serdeable.Serializable(using = GateSerde.class)
        GateValue gate
    ) {
    }

    @Serdeable
    public record CrossRegB(
        @Nullable
        @Serdeable.Deserializable(using = CrossRegARefSerde.class)
        @Serdeable.Serializable(using = CrossRegARefSerde.class)
        CrossRegARef a
    ) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class CrossRegistryBridge {
        private volatile SerdeRegistry reg1;
        private volatile SerdeRegistry reg2;

        void bind(SerdeRegistry reg1, SerdeRegistry reg2) {
            this.reg1 = reg1;
            this.reg2 = reg2;
        }

        SerdeRegistry reg1() {
            return reg1;
        }

        SerdeRegistry reg2() {
            return reg2;
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class CrossRegBRefSerde implements Deserializer<CrossRegBRef>, Serializer<CrossRegBRef> {
        private final CrossRegistryBridge bridge;

        CrossRegBRefSerde(CrossRegistryBridge bridge) {
            this.bridge = bridge;
        }

        @Override
        public Deserializer<CrossRegBRef> createSpecific(DecoderContext context, Argument<? super CrossRegBRef> type) throws SerdeException {
            DecoderContext ctx2 = bridge.reg2().newDecoderContext(null);
            Argument<CrossRegB> argB = Argument.of(CrossRegB.class);
            Deserializer<? extends CrossRegB> deserB = ctx2.findDeserializer(argB).createSpecific(ctx2, argB);
            return new Deserializer<>() {
                @Override
                public @Nullable CrossRegBRef deserialize(Decoder decoder, DecoderContext c, Argument<? super CrossRegBRef> t) throws IOException {
                    return new CrossRegBRef(deserB.deserializeNullable(decoder, ctx2, argB));
                }

                @Override
                public @Nullable CrossRegBRef deserializeNullable(Decoder decoder, DecoderContext c, Argument<? super CrossRegBRef> t) throws IOException {
                    if (decoder.decodeNull()) {
                        return null;
                    }
                    return deserialize(decoder, c, t);
                }
            };
        }

        @Override
        public Serializer<CrossRegBRef> createSpecific(EncoderContext context, Argument<? extends CrossRegBRef> type) throws SerdeException {
            EncoderContext ctx2 = bridge.reg2().newEncoderContext(null);
            Argument<CrossRegB> argB = Argument.of(CrossRegB.class);
            @SuppressWarnings("unchecked")
            Serializer<CrossRegB> serB = (Serializer<CrossRegB>) ctx2.findSerializer(argB).createSpecific(ctx2, argB);
            return (encoder, c, t, value) -> {
                if (value == null || value.value() == null) {
                    encoder.encodeNull();
                } else {
                    serB.serialize(encoder, ctx2, argB, value.value());
                }
            };
        }

        @Override
        public CrossRegBRef deserialize(Decoder decoder, DecoderContext context, Argument<? super CrossRegBRef> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends CrossRegBRef> type, CrossRegBRef value) throws IOException {
            throw new SerdeException("Specific serializer expected");
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class CrossRegARefSerde implements Deserializer<CrossRegARef>, Serializer<CrossRegARef> {
        private final CrossRegistryBridge bridge;

        CrossRegARefSerde(CrossRegistryBridge bridge) {
            this.bridge = bridge;
        }

        @Override
        public Deserializer<CrossRegARef> createSpecific(DecoderContext context, Argument<? super CrossRegARef> type) throws SerdeException {
            DecoderContext ctx1 = bridge.reg1().newDecoderContext(null);
            Argument<CrossRegA> argA = Argument.of(CrossRegA.class);
            Deserializer<? extends CrossRegA> deserA = ctx1.findDeserializer(argA).createSpecific(ctx1, argA);
            return new Deserializer<>() {
                @Override
                public @Nullable CrossRegARef deserialize(Decoder decoder, DecoderContext c, Argument<? super CrossRegARef> t) throws IOException {
                    return new CrossRegARef(deserA.deserializeNullable(decoder, ctx1, argA));
                }

                @Override
                public @Nullable CrossRegARef deserializeNullable(Decoder decoder, DecoderContext c, Argument<? super CrossRegARef> t) throws IOException {
                    if (decoder.decodeNull()) {
                        return null;
                    }
                    return deserialize(decoder, c, t);
                }
            };
        }

        @Override
        public Serializer<CrossRegARef> createSpecific(EncoderContext context, Argument<? extends CrossRegARef> type) throws SerdeException {
            EncoderContext ctx1 = bridge.reg1().newEncoderContext(null);
            Argument<CrossRegA> argA = Argument.of(CrossRegA.class);
            @SuppressWarnings("unchecked")
            Serializer<CrossRegA> serA = (Serializer<CrossRegA>) ctx1.findSerializer(argA).createSpecific(ctx1, argA);
            return (encoder, c, t, value) -> {
                if (value == null || value.value() == null) {
                    encoder.encodeNull();
                } else {
                    serA.serialize(encoder, ctx1, argA, value.value());
                }
            };
        }

        @Override
        public CrossRegARef deserialize(Decoder decoder, DecoderContext context, Argument<? super CrossRegARef> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends CrossRegARef> type, CrossRegARef value) throws IOException {
            throw new SerdeException("Specific serializer expected");
        }
    }

    public record RetryNodeHolder(RetryNode value) {
    }

    public record FlakyValue(String value) {
    }

    @Serdeable
    public record RetryOuter(@Serdeable.Deserializable(using = CatchingRetryDeserializer.class) RetryNodeHolder node) {
    }

    @Serdeable
    @JsonTypeInfo(use = JsonTypeInfo.Id.DEDUCTION)
    @JsonSubTypes({
        @JsonSubTypes.Type(value = RetryGoodChild.class),
        @JsonSubTypes.Type(value = RetryFlakyChild.class)
    })
    public sealed interface RetryNode permits RetryGoodChild, RetryFlakyChild {
    }

    @Serdeable
    public record RetryGoodChild(String good) implements RetryNode {
    }

    @Serdeable
    public record RetryFlakyChild(@Serdeable.Deserializable(using = FailOnceFlakyDeserializer.class) FlakyValue flaky) implements RetryNode {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class FailOnceFlakyDeserializer implements Deserializer<FlakyValue> {
        private final AtomicBoolean shouldFail = new AtomicBoolean(true);

        @Override
        public Deserializer<FlakyValue> createSpecific(DecoderContext context, Argument<? super FlakyValue> type) throws SerdeException {
            if (shouldFail.compareAndSet(true, false)) {
                throw new SerdeException("Transient subtype initialization failure");
            }
            return this;
        }

        @Override
        public FlakyValue deserialize(Decoder decoder, DecoderContext context, Argument<? super FlakyValue> type) throws IOException {
            return new FlakyValue(decoder.decodeString());
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class CatchingRetryDeserializer implements Deserializer<RetryNodeHolder> {
        @Override
        public Deserializer<RetryNodeHolder> createSpecific(DecoderContext context, Argument<? super RetryNodeHolder> type) throws SerdeException {
            Argument<RetryNode> nodeArg = Argument.of(RetryNode.class);
            try {
                context.findDeserializer(nodeArg).createSpecific(context, nodeArg);
                throw new AssertionError("First attempt was expected to fail");
            } catch (SerdeException ignored) {
                @SuppressWarnings("unchecked")
                Deserializer<RetryNode> retried = (Deserializer<RetryNode>) context.findDeserializer(nodeArg).createSpecific(context, nodeArg);
                return (decoder, decoderContext, holderType) -> new RetryNodeHolder(retried.deserialize(decoder, decoderContext, nodeArg));
            }
        }

        @Override
        public RetryNodeHolder deserialize(Decoder decoder, DecoderContext context, Argument<? super RetryNodeHolder> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    @Serdeable
    @JsonTypeInfo(use = JsonTypeInfo.Id.DEDUCTION)
    @JsonSubTypes({
        @JsonSubTypes.Type(value = BoundSub.class),
        @JsonSubTypes.Type(value = BoundLeaf.class)
    })
    public sealed interface BoundSuper permits BoundSub, BoundLeaf {
    }

    @Serdeable
    public record BoundSub(
        @Nullable BoundSuper parent,
        @Serdeable.Deserializable(using = DocumentBoundGateSerde.class) BoundToken token
    ) implements BoundSuper {
    }

    @Serdeable
    public record BoundLeaf(String leaf) implements BoundSuper {
    }

    public record NestedMapperValue(String value) {
    }

    @Serdeable
    public record MapperCycleA(
        @Serdeable.Deserializable(using = NestedMapperValueSerde.class)
        @Serdeable.Serializable(using = NestedMapperValueSerde.class)
        NestedMapperValue nested,
        @Serdeable.Deserializable(using = GateSerde.class)
        @Serdeable.Serializable(using = GateSerde.class)
        GateValue gate
    ) {
    }

    @Serdeable
    public record MapperCycleB(List<MapperCycleA> owners) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class NestedMapperValueSerde implements Deserializer<NestedMapperValue>, Serializer<NestedMapperValue> {
        private final ObjectMapper mapper;
        private final AtomicBoolean nestedReadDone = new AtomicBoolean(false);
        private final AtomicBoolean nestedWriteDone = new AtomicBoolean(false);

        NestedMapperValueSerde(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        @Override
        public Deserializer<NestedMapperValue> createSpecific(DecoderContext context, Argument<? super NestedMapperValue> type) throws SerdeException {
            if (nestedReadDone.compareAndSet(false, true)) {
                try {
                    mapper.readValue("{\"owners\":[]}", MapperCycleB.class);
                } catch (IOException e) {
                    throw new SerdeException("Nested mapper read failed", e);
                }
            }
            return this;
        }

        @Override
        public Serializer<NestedMapperValue> createSpecific(EncoderContext context, Argument<? extends NestedMapperValue> type) throws SerdeException {
            if (nestedWriteDone.compareAndSet(false, true)) {
                try {
                    mapper.writeValueAsString(new MapperCycleB(List.of()));
                } catch (IOException e) {
                    throw new SerdeException("Nested mapper write failed", e);
                }
            }
            return this;
        }

        @Override
        public NestedMapperValue deserialize(Decoder decoder, DecoderContext context, Argument<? super NestedMapperValue> type) throws IOException {
            return new NestedMapperValue(decoder.decodeString());
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends NestedMapperValue> type, NestedMapperValue value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    public record FailingNestedMapperValue(String value) {
    }

    @Serdeable
    public record FailingMapperCycleA(
        @Serdeable.Deserializable(using = FailingNestedMapperValueSerde.class)
        FailingNestedMapperValue nested,
        @Serdeable.Deserializable(using = MissingDeserializer.class)
        String broken
    ) {
    }

    @Serdeable
    public record FailingMapperCycleB(List<FailingMapperCycleA> owners) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class FailingNestedMapperValueSerde implements Deserializer<FailingNestedMapperValue> {
        private final ObjectMapper mapper;

        FailingNestedMapperValueSerde(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        @Override
        public Deserializer<FailingNestedMapperValue> createSpecific(DecoderContext context, Argument<? super FailingNestedMapperValue> type) throws SerdeException {
            try {
                mapper.readValue("{\"owners\":[]}", FailingMapperCycleB.class);
            } catch (IOException e) {
                throw new SerdeException("Nested mapper read failed", e);
            }
            return this;
        }

        @Override
        public FailingNestedMapperValue deserialize(Decoder decoder, DecoderContext context, Argument<? super FailingNestedMapperValue> type) throws IOException {
            return new FailingNestedMapperValue(decoder.decodeString());
        }
    }

    public record DeadlockBRef(@Nullable DeadlockB value) {
    }

    public record DeadlockARef(@Nullable DeadlockA value) {
    }

    @Serdeable
    public record DeadlockA(@Nullable @Serdeable.Deserializable(using = DeadlockBRefSerde.class) DeadlockBRef b) {
    }

    @Serdeable
    public record DeadlockB(@Nullable @Serdeable.Deserializable(using = DeadlockARefSerde.class) DeadlockARef a) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class DeadlockBridge {
        private volatile SerdeRegistry reg1;
        private volatile SerdeRegistry reg2;
        private final CyclicBarrier barrier = new CyclicBarrier(2);
        private final AtomicBoolean aPaused = new AtomicBoolean(false);
        private final AtomicBoolean bPaused = new AtomicBoolean(false);

        void bind(SerdeRegistry reg1, SerdeRegistry reg2) {
            this.reg1 = reg1;
            this.reg2 = reg2;
        }

        SerdeRegistry reg1() {
            return reg1;
        }

        SerdeRegistry reg2() {
            return reg2;
        }

        void awaitFirstA() throws SerdeException {
            if (aPaused.compareAndSet(false, true)) {
                awaitBarrier();
            }
        }

        void awaitFirstB() throws SerdeException {
            if (bPaused.compareAndSet(false, true)) {
                awaitBarrier();
            }
        }

        private void awaitBarrier() throws SerdeException {
            try {
                barrier.await(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new SerdeException("Barrier wait failed", e);
            }
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class DeadlockBRefSerde implements Deserializer<DeadlockBRef> {
        private final DeadlockBridge bridge;

        DeadlockBRefSerde(DeadlockBridge bridge) {
            this.bridge = bridge;
        }

        @Override
        public Deserializer<DeadlockBRef> createSpecific(DecoderContext context, Argument<? super DeadlockBRef> type) throws SerdeException {
            bridge.awaitFirstA();
            DecoderContext ctx2 = bridge.reg2().newDecoderContext(null);
            Argument<DeadlockB> argB = Argument.of(DeadlockB.class);
            Deserializer<? extends DeadlockB> deserB = ctx2.findDeserializer(argB).createSpecific(ctx2, argB);
            return (decoder, c, t) -> new DeadlockBRef(deserB.deserializeNullable(decoder, ctx2, argB));
        }

        @Override
        public DeadlockBRef deserialize(Decoder decoder, DecoderContext context, Argument<? super DeadlockBRef> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class DeadlockARefSerde implements Deserializer<DeadlockARef> {
        private final DeadlockBridge bridge;

        DeadlockARefSerde(DeadlockBridge bridge) {
            this.bridge = bridge;
        }

        @Override
        public Deserializer<DeadlockARef> createSpecific(DecoderContext context, Argument<? super DeadlockARef> type) throws SerdeException {
            bridge.awaitFirstB();
            DecoderContext ctx1 = bridge.reg1().newDecoderContext(null);
            Argument<DeadlockA> argA = Argument.of(DeadlockA.class);
            Deserializer<? extends DeadlockA> deserA = ctx1.findDeserializer(argA).createSpecific(ctx1, argA);
            return (decoder, c, t) -> new DeadlockARef(deserA.deserializeNullable(decoder, ctx1, argA));
        }

        @Override
        public DeadlockARef deserialize(Decoder decoder, DecoderContext context, Argument<? super DeadlockARef> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    public record AsyncWorkerValue(String value) {
    }

    @Serdeable
    public record AsyncWorkerOuter(@Serdeable.Deserializable(using = AsyncWorkerValueSerde.class) AsyncWorkerValue value) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class AsyncWorkerValueSerde implements Deserializer<AsyncWorkerValue> {
        private volatile ObjectMapper independentMapper;

        void bindIndependentMapper(ObjectMapper independentMapper) {
            this.independentMapper = independentMapper;
        }

        @Override
        public Deserializer<AsyncWorkerValue> createSpecific(DecoderContext context, Argument<? super AsyncWorkerValue> type) throws SerdeException {
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                SimpleBox workerResult = worker.submit(
                    () -> independentMapper.readValue("{\"value\":\"worker-ok\"}", SimpleBox.class)
                ).get(5, TimeUnit.SECONDS);
                String suffix = workerResult.value();
                return (decoder, c, t) -> new AsyncWorkerValue(decoder.decodeString() + ":" + suffix);
            } catch (Exception e) {
                throw new SerdeException("Independent worker lookup failed or deadlocked", e);
            } finally {
                worker.shutdownNow();
            }
        }

        @Override
        public AsyncWorkerValue deserialize(Decoder decoder, DecoderContext context, Argument<? super AsyncWorkerValue> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    public record SyncThenAsyncWorkerValue(String value) {
    }

    @Serdeable
    public record SyncThenAsyncWorkerOuter(
        @Serdeable.Deserializable(using = SyncThenAsyncWorkerSerde.class) SyncThenAsyncWorkerValue value
    ) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class SyncThenAsyncWorkerSerde implements Deserializer<SyncThenAsyncWorkerValue> {
        private volatile ObjectMapper independentMapper;

        void bindIndependentMapper(ObjectMapper independentMapper) {
            this.independentMapper = independentMapper;
        }

        @Override
        public Deserializer<SyncThenAsyncWorkerValue> createSpecific(DecoderContext context, Argument<? super SyncThenAsyncWorkerValue> type) throws SerdeException {
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                SimpleBox syncResult = independentMapper.readValue("{\"value\":\"sync-ok\"}", SimpleBox.class);
                SimpleBox workerResult = worker.submit(
                    () -> independentMapper.readValue("{\"value\":\"worker-ok\"}", SimpleBox.class)
                ).get(2, TimeUnit.SECONDS);
                String suffix = syncResult.value() + ":" + workerResult.value();
                return (decoder, c, t) -> new SyncThenAsyncWorkerValue(decoder.decodeString() + ":" + suffix);
            } catch (Exception e) {
                throw new SerdeException("Synchronous-then-worker independent lookup failed or deadlocked", e);
            } finally {
                worker.shutdownNow();
            }
        }

        @Override
        public SyncThenAsyncWorkerValue deserialize(Decoder decoder, DecoderContext context, Argument<? super SyncThenAsyncWorkerValue> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    @Serdeable
    public record SelfContainedCycleM(String label, List<SelfContainedCycleN> children) {
    }

    @Serdeable
    public record SelfContainedCycleN(List<SelfContainedCycleM> parents) {
    }

    @Serdeable
    public record TransitiveA(
        List<TransitiveB> b,
        List<TransitiveC> c,
        @Serdeable.Deserializable(using = GateSerde.class) GateValue gate
    ) {
    }

    @Serdeable
    public record TransitiveB(List<TransitiveA> a) {
    }

    @Serdeable
    public record TransitiveC(List<TransitiveB> b) {
    }

    public record SeparateCtxVal(String value) {
    }

    @Serdeable
    public record SeparateCtxOuter(
        @Serdeable.Deserializable(using = SeparateCtxOuterSerde.class) SeparateCtxVal val
    ) {
    }

    @Serdeable
    public record SeparateCtxRetryOuter(
        @Serdeable.Deserializable(using = SeparateCtxOuterSerde.class) SeparateCtxVal val,
        @Serdeable.Deserializable(using = RollbackEdgeFlakySerde.class) RollbackEdgeFlakyVal flaky
    ) {
    }

    @Serdeable
    public record LateBoundCycleA(
        List<LateBoundCycleB> b,
        List<LateBoundCycleC> c,
        @Serdeable.Deserializable(using = DocumentBoundGateSerde.class) BoundToken bound
    ) {
    }

    @Serdeable
    public record LateBoundCycleB(List<LateBoundCycleA> a) {
    }

    @Serdeable
    public record LateBoundCycleC(List<LateBoundCycleB> b) {
    }

    @Internal
    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class SeparateCtxOuterSerde implements Deserializer<SeparateCtxVal> {
        private final SerdeRegistry registry;

        SeparateCtxOuterSerde(SerdeRegistry registry) {
            this.registry = registry;
        }

        @Override
        public Deserializer<SeparateCtxVal> createSpecific(DecoderContext context, Argument<? super SeparateCtxVal> type) throws SerdeException {
            DecoderContext separateContext = registry.newDecoderContext(null);
            Argument<LateBoundCycleA> cycleArg = Argument.of(LateBoundCycleA.class);
            separateContext.findDeserializer(cycleArg).createSpecific(separateContext, cycleArg);
            return this;
        }

        @Override
        public SeparateCtxVal deserialize(Decoder decoder, DecoderContext context, Argument<? super SeparateCtxVal> type) throws IOException {
            return new SeparateCtxVal(decoder.decodeString());
        }
    }

    public record PreclaimedTriggerVal(String value) {
    }

    @Serdeable
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = PreclaimedLeafA.class, name = "leaf")
    })
    public abstract static class PreclaimedParent {
        @Serdeable.Deserializable(using = PreclaimedTriggerSerde.class)
        private PreclaimedTriggerVal trigger;

        public PreclaimedTriggerVal getTrigger() {
            return trigger;
        }

        public void setTrigger(PreclaimedTriggerVal trigger) {
            this.trigger = trigger;
        }
    }

    @Serdeable
    public static final class PreclaimedLeafA extends PreclaimedParent {
        private String leafValue;

        public String getLeafValue() {
            return leafValue;
        }

        public void setLeafValue(String leafValue) {
            this.leafValue = leafValue;
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class PreclaimedTriggerSerde implements Deserializer<PreclaimedTriggerVal> {
        private final ObjectMapper mapper;
        private final AtomicBoolean ran = new AtomicBoolean(false);
        private volatile String suffix = "";

        PreclaimedTriggerSerde(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        @Override
        public Deserializer<PreclaimedTriggerVal> createSpecific(DecoderContext context, Argument<? super PreclaimedTriggerVal> type) throws SerdeException {
            if (!ran.compareAndSet(false, true)) {
                return (decoder, c, t) -> new PreclaimedTriggerVal(decoder.decodeString() + ":" + suffix);
            }
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                PreclaimedLeafA syncResult = mapper.readValue("{\"leafValue\":\"sync-leaf\"}", PreclaimedLeafA.class);
                PreclaimedLeafA workerResult = worker.submit(
                    () -> mapper.readValue("{\"leafValue\":\"worker-leaf\"}", PreclaimedLeafA.class)
                ).get(2, TimeUnit.SECONDS);
                suffix = syncResult.getLeafValue() + ":" + workerResult.getLeafValue();
                return (decoder, c, t) -> new PreclaimedTriggerVal(decoder.decodeString() + ":" + suffix);
            } catch (Exception e) {
                throw new SerdeException("Preclaimed subtype synchronous-then-worker lookup failed or deadlocked", e);
            } finally {
                worker.shutdownNow();
            }
        }

        @Override
        public PreclaimedTriggerVal deserialize(Decoder decoder, DecoderContext context, Argument<? super PreclaimedTriggerVal> type) throws IOException {
            return new PreclaimedTriggerVal(decoder.decodeString());
        }
    }

    public record SiblingWorkerVal(String value) {
    }

    @Serdeable
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = SiblingLeafA.class, name = "a"),
        @JsonSubTypes.Type(value = SiblingLeafB.class, name = "b")
    })
    public sealed interface SiblingParent permits SiblingLeafA, SiblingLeafB {
    }

    @Serdeable
    public record SiblingLeafA(String value) implements SiblingParent {
    }

    @Serdeable
    public record SiblingLeafB(
        @Serdeable.Deserializable(using = SiblingSubtypeWorkerSerde.class) SiblingWorkerVal val
    ) implements SiblingParent {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class SiblingSubtypeWorkerSerde implements Deserializer<SiblingWorkerVal> {
        private final ObjectMapper mapper;

        SiblingSubtypeWorkerSerde(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        @Override
        public Deserializer<SiblingWorkerVal> createSpecific(DecoderContext context, Argument<? super SiblingWorkerVal> type) throws SerdeException {
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                SiblingLeafA syncResult = mapper.readValue("{\"value\":\"sync-a\"}", SiblingLeafA.class);
                SiblingLeafA workerResult = worker.submit(
                    () -> mapper.readValue("{\"value\":\"worker-a\"}", SiblingLeafA.class)
                ).get(2, TimeUnit.SECONDS);
                String suffix = syncResult.value() + ":" + workerResult.value();
                return (decoder, c, t) -> new SiblingWorkerVal(decoder.decodeString() + ":" + suffix);
            } catch (Exception e) {
                throw new SerdeException("Sibling subtype synchronous-then-worker lookup failed or deadlocked", e);
            } finally {
                worker.shutdownNow();
            }
        }

        @Override
        public SiblingWorkerVal deserialize(Decoder decoder, DecoderContext context, Argument<? super SiblingWorkerVal> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    public record PreclaimedRetryTriggerVal(String value) {
    }

    @Serdeable
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = PreclaimedRetryLeaf.class, name = "flaky")
    })
    public abstract static class PreclaimedRetryParent {
        @Serdeable.Deserializable(using = PreclaimedRetryTriggerSerde.class)
        private PreclaimedRetryTriggerVal trigger;

        public PreclaimedRetryTriggerVal getTrigger() {
            return trigger;
        }

        public void setTrigger(PreclaimedRetryTriggerVal trigger) {
            this.trigger = trigger;
        }
    }

    @Serdeable
    public static final class PreclaimedRetryLeaf extends PreclaimedRetryParent {
        @Serdeable.Deserializable(using = RollbackEdgeFlakySerde.class)
        private RollbackEdgeFlakyVal flaky;

        public RollbackEdgeFlakyVal getFlaky() {
            return flaky;
        }

        public void setFlaky(RollbackEdgeFlakyVal flaky) {
            this.flaky = flaky;
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class PreclaimedRetryTriggerSerde implements Deserializer<PreclaimedRetryTriggerVal> {
        private final ObjectMapper mapper;
        private final AtomicBoolean ran = new AtomicBoolean(false);
        private final AtomicReference<Throwable> caughtFailure = new AtomicReference<>();

        PreclaimedRetryTriggerSerde(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        Throwable caughtFailure() {
            return caughtFailure.get();
        }

        @Override
        public Deserializer<PreclaimedRetryTriggerVal> createSpecific(DecoderContext context, Argument<? super PreclaimedRetryTriggerVal> type) throws SerdeException {
            if (ran.compareAndSet(false, true)) {
                try {
                    mapper.readValue("{\"flaky\":\"first\"}", PreclaimedRetryLeaf.class);
                    throw new AssertionError("First attempt to initialize adopted subtype should have failed");
                } catch (IOException e) {
                    caughtFailure.set(e);
                }
            }
            return this;
        }

        @Override
        public PreclaimedRetryTriggerVal deserialize(Decoder decoder, DecoderContext context, Argument<? super PreclaimedRetryTriggerVal> type) throws IOException {
            return new PreclaimedRetryTriggerVal(decoder.decodeString());
        }
    }

    public record SharedUnwrappedTrigger(String value) {
    }

    @Serdeable
    public record SharedUnwrappedChild(String childValue) {
    }

    @Serdeable
    public record SharedUnwrappedNested(
        @JsonUnwrapped SharedUnwrappedChild child,
        String nestedLabel
    ) {
    }

    @Serdeable
    public record SharedUnwrappedOuter(
        @JsonUnwrapped SharedUnwrappedChild child,
        @Serdeable.Deserializable(using = SharedUnwrappedWorkerSerde.class) SharedUnwrappedTrigger trigger
    ) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class SharedUnwrappedWorkerSerde implements Deserializer<SharedUnwrappedTrigger> {
        private final ObjectMapper mapper;

        SharedUnwrappedWorkerSerde(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        @Override
        public Deserializer<SharedUnwrappedTrigger> createSpecific(DecoderContext context, Argument<? super SharedUnwrappedTrigger> type) throws SerdeException {
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                SharedUnwrappedNested syncResult = mapper.readValue(
                    "{\"childValue\":\"sync-child\",\"nestedLabel\":\"sync-nested\"}",
                    SharedUnwrappedNested.class
                );
                SharedUnwrappedNested workerResult = worker.submit(
                    () -> mapper.readValue(
                        "{\"childValue\":\"worker-child\",\"nestedLabel\":\"worker-nested\"}",
                        SharedUnwrappedNested.class
                    )
                ).get(2, TimeUnit.SECONDS);
                String suffix = syncResult.child().childValue() + "/" + syncResult.nestedLabel()
                    + ":" + workerResult.child().childValue() + "/" + workerResult.nestedLabel();
                return (decoder, c, t) -> new SharedUnwrappedTrigger(decoder.decodeString() + ":" + suffix);
            } catch (Exception e) {
                throw new SerdeException("Shared unwrapped child nested-then-worker lookup failed or deadlocked", e);
            } finally {
                worker.shutdownNow();
            }
        }

        @Override
        public SharedUnwrappedTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super SharedUnwrappedTrigger> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    public record NestedCycleWorkerValue(String value) {
    }

    @Serdeable
    public record NestedCycleWorkerOuter(
        @Serdeable.Deserializable(using = NestedCycleWorkerSerde.class) NestedCycleWorkerValue value
    ) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class NestedCycleWorkerSerde implements Deserializer<NestedCycleWorkerValue> {
        private volatile ObjectMapper independentMapper;

        void bindIndependentMapper(ObjectMapper independentMapper) {
            this.independentMapper = independentMapper;
        }

        @Override
        public Deserializer<NestedCycleWorkerValue> createSpecific(DecoderContext context, Argument<? super NestedCycleWorkerValue> type) throws SerdeException {
            ExecutorService worker = Executors.newSingleThreadExecutor();
            try {
                SelfContainedCycleM syncResult = independentMapper.readValue(
                    "{\"label\":\"sync-cycle\",\"children\":[{\"parents\":[]}]}",
                    SelfContainedCycleM.class
                );
                SelfContainedCycleN workerResult = worker.submit(
                    () -> independentMapper.readValue(
                        "{\"parents\":[{\"label\":\"worker-cycle\",\"children\":[]}]}",
                        SelfContainedCycleN.class
                    )
                ).get(2, TimeUnit.SECONDS);
                String suffix = syncResult.label() + ":" + workerResult.parents().get(0).label();
                return (decoder, c, t) -> new NestedCycleWorkerValue(decoder.decodeString() + ":" + suffix);
            } catch (Exception e) {
                throw new SerdeException("Self-contained nested cycle lookup failed or deadlocked", e);
            } finally {
                worker.shutdownNow();
            }
        }

        @Override
        public NestedCycleWorkerValue deserialize(Decoder decoder, DecoderContext context, Argument<? super NestedCycleWorkerValue> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    public record EvictableVal(String value) {
    }

    @Serdeable
    public record EvictableTarget(@Serdeable.Deserializable(using = PauseThenFailOnceSerde.class) EvictableVal val) {
    }

    public record RollbackWakeVal(String value) {
    }

    @Serdeable
    public record RollbackWakeOuter(@Serdeable.Deserializable(using = CatchAndDelegateSerde.class) RollbackWakeVal value) {
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class PauseThenFailOnceSerde implements Deserializer<EvictableVal> {
        private final AtomicBoolean firstAttempt = new AtomicBoolean(true);
        private final CountDownLatch firstEntered = new CountDownLatch(1);
        private final CountDownLatch allowFail = new CountDownLatch(1);

        boolean awaitFirstAttemptEntered(long timeout, TimeUnit unit) throws InterruptedException {
            return firstEntered.await(timeout, unit);
        }

        void allowFirstAttemptToFail() {
            allowFail.countDown();
        }

        @Override
        public Deserializer<EvictableVal> createSpecific(DecoderContext context, Argument<? super EvictableVal> type) throws SerdeException {
            if (firstAttempt.compareAndSet(true, false)) {
                firstEntered.countDown();
                try {
                    if (!allowFail.await(5, TimeUnit.SECONDS)) {
                        throw new SerdeException("Timed out waiting to fail first attempt");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SerdeException("Interrupted waiting to fail first attempt", e);
                }
                throw new SerdeException("Intentional nested failure");
            }
            return this;
        }

        @Override
        public EvictableVal deserialize(Decoder decoder, DecoderContext context, Argument<? super EvictableVal> type) throws IOException {
            return new EvictableVal(decoder.decodeString());
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class CatchAndDelegateSerde implements Deserializer<RollbackWakeVal> {
        private final ObjectMapper mapper;
        private volatile Future<EvictableTarget> workerFuture;

        CatchAndDelegateSerde(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        void bindWorkerFuture(Future<EvictableTarget> workerFuture) {
            this.workerFuture = workerFuture;
        }

        @Override
        public Deserializer<RollbackWakeVal> createSpecific(DecoderContext context, Argument<? super RollbackWakeVal> type) throws SerdeException {
            try {
                mapper.readValue("{\"val\":\"first\"}", EvictableTarget.class);
                throw new AssertionError("First nested read should have failed");
            } catch (IOException ignored) {
                try {
                    EvictableTarget recovered = workerFuture.get(5, TimeUnit.SECONDS);
                    String suffix = recovered.val().value();
                    return (decoder, c, t) -> new RollbackWakeVal(decoder.decodeString() + ":" + suffix);
                } catch (Exception e) {
                    throw new SerdeException("Worker blocked on evicted claim failed or deadlocked", e);
                }
            }
        }

        @Override
        public RollbackWakeVal deserialize(Decoder decoder, DecoderContext context, Argument<? super RollbackWakeVal> type) throws IOException {
            throw new SerdeException("Specific deserializer expected");
        }
    }

    public record RollbackEdgeVal(String value) {
    }

    public record RollbackEdgeLinkVal(String value) {
    }

    public record RollbackEdgeFlakyVal(String value) {
    }

    @Serdeable
    public record RollbackEdgeOuter(
        @Serdeable.Deserializable(using = RollbackEdgeOuterSerde.class) RollbackEdgeVal val,
        @Serdeable.Deserializable(using = DocumentBoundGateSerde.class) BoundToken bound
    ) {
    }

    @Serdeable
    public record RollbackEdgeInner(
        @Serdeable.Deserializable(using = RollbackEdgeLinkSerde.class) RollbackEdgeLinkVal link,
        @Serdeable.Deserializable(using = RollbackEdgeFlakySerde.class) RollbackEdgeFlakyVal flaky
    ) {
    }

    @Internal
    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class RollbackEdgeFlakySerde implements Deserializer<RollbackEdgeFlakyVal> {
        private final AtomicBoolean shouldFail = new AtomicBoolean(true);
        private final AtomicInteger createSpecificCalls = new AtomicInteger();

        int createSpecificCalls() {
            return createSpecificCalls.get();
        }

        @Override
        public Deserializer<RollbackEdgeFlakyVal> createSpecific(DecoderContext context, Argument<? super RollbackEdgeFlakyVal> type) throws SerdeException {
            createSpecificCalls.incrementAndGet();
            if (shouldFail.compareAndSet(true, false)) {
                throw new SerdeException("Transient nested standalone failure");
            }
            return this;
        }

        @Override
        public RollbackEdgeFlakyVal deserialize(Decoder decoder, DecoderContext context, Argument<? super RollbackEdgeFlakyVal> type) throws IOException {
            return new RollbackEdgeFlakyVal(decoder.decodeString());
        }
    }

    @Internal
    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class RollbackEdgeLinkSerde implements Deserializer<RollbackEdgeLinkVal> {
        private final AtomicBoolean firstAttempt = new AtomicBoolean(true);
        private final CountDownLatch workerEntered = new CountDownLatch(1);
        private final CountDownLatch releaseWorker = new CountDownLatch(1);

        boolean awaitWorkerEntered(long timeout, TimeUnit unit) throws InterruptedException {
            return workerEntered.await(timeout, unit);
        }

        void releaseWorker() {
            releaseWorker.countDown();
        }

        @Override
        public Deserializer<RollbackEdgeLinkVal> createSpecific(DecoderContext context, Argument<? super RollbackEdgeLinkVal> type) throws SerdeException {
            if (firstAttempt.compareAndSet(true, false)) {
                Argument<RollbackEdgeOuter> outerArg = Argument.of(RollbackEdgeOuter.class);
                context.findDeserializer(outerArg).createSpecific(context, outerArg);
                return this;
            }
            workerEntered.countDown();
            try {
                if (!releaseWorker.await(5, TimeUnit.SECONDS)) {
                    throw new SerdeException("Timed out waiting to release worker inside RollbackEdgeLinkSerde");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SerdeException("Interrupted while waiting in RollbackEdgeLinkSerde", e);
            }
            return this;
        }

        @Override
        public RollbackEdgeLinkVal deserialize(Decoder decoder, DecoderContext context, Argument<? super RollbackEdgeLinkVal> type) throws IOException {
            return new RollbackEdgeLinkVal(decoder.decodeString());
        }
    }

    @Singleton
    @Requires(property = ENABLED_PROPERTY, value = StringUtils.TRUE)
    static final class RollbackEdgeOuterSerde implements Deserializer<RollbackEdgeVal> {
        private final CountDownLatch nestedRollbackDone = new CountDownLatch(1);
        private final CountDownLatch allowOuterToPublish = new CountDownLatch(1);
        private volatile DeserBean<RollbackEdgeInner> standaloneInner;

        void bindStandaloneInner(DeserBean<RollbackEdgeInner> standaloneInner) {
            this.standaloneInner = standaloneInner;
        }

        boolean awaitNestedRollbackDone(long timeout, TimeUnit unit) throws InterruptedException {
            return nestedRollbackDone.await(timeout, unit);
        }

        void allowOuterToPublish() {
            allowOuterToPublish.countDown();
        }

        @Override
        public Deserializer<RollbackEdgeVal> createSpecific(DecoderContext context, Argument<? super RollbackEdgeVal> type) throws SerdeException {
            try {
                standaloneInner.initialize(new ReentrantLock(), context);
                throw new AssertionError("First standalone initialization should have failed");
            } catch (SerdeException ignored) {
                nestedRollbackDone.countDown();
                try {
                    if (!allowOuterToPublish.await(5, TimeUnit.SECONDS)) {
                        throw new SerdeException("Timed out waiting to publish outer wave");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SerdeException("Interrupted while waiting to publish outer wave", e);
                }
                return this;
            }
        }

        @Override
        public RollbackEdgeVal deserialize(Decoder decoder, DecoderContext context, Argument<? super RollbackEdgeVal> type) throws IOException {
            return new RollbackEdgeVal(decoder.decodeString());
        }
    }

    @Serdeable
    public static final class MergeBox {
        private String value;

        public MergeBox() {
        }

        public MergeBox(String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }
    }

    @Serdeable
    public static final class RetryDerivedStateBean {
        private String text;
        @JsonMerge
        private MergeBox box;
        @Serdeable.Deserializable(using = FailOnceFlakyDeserializer.class)
        private FlakyValue flaky;

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        public MergeBox getBox() {
            return box;
        }

        public void setBox(MergeBox box) {
            this.box = box;
        }

        public FlakyValue getFlaky() {
            return flaky;
        }

        public void setFlaky(FlakyValue flaky) {
            this.flaky = flaky;
        }
    }
}
