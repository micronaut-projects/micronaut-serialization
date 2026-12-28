package io.micronaut.serde.support.deserializers;

import com.fasterxml.jackson.annotation.JsonMerge;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.annotation.MutableAnnotationMetadata;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.annotation.SerdeableGenerated;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.util.DecoderValueKind;
import io.micronaut.serde.support.util.JsonNodeDecoder;
import io.micronaut.serde.util.DocumentContextTracker;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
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

class ConcurrentCyclicDeserBeanInitTest {

    private static final String SPEC_NAME = "spec.name";
    private static final Map<String, Object> RUNTIME_SERDES = Map.of(
        "micronaut.serde.serialization.disable-generated-serializer", true,
        "micronaut.serde.deserialization.disable-generated-deserializer", true
    );
    private static final String DEDUCTION_JSON =
        "{\"left\":{\"value\":\"a\"},\"right\":{\"left\":{\"value\":\"b\"},\"right\":{\"value\":\"c\"}}}";
    private static final String NAMED_JSON =
        "{\"type\":\"branch\",\"left\":{\"type\":\"leaf\",\"value\":\"a\"},\"right\":{\"type\":\"leaf\",\"value\":\"b\"}}";

    private static ApplicationContext runContext() {
        return ApplicationContext.run(RUNTIME_SERDES);
    }

    private static ApplicationContext runContext(String spec) {
        return ApplicationContext.run(Map.of(
            "micronaut.serde.serialization.disable-generated-serializer", true,
            "micronaut.serde.deserialization.disable-generated-deserializer", true,
            SPEC_NAME, spec
        ));
    }

    @Test
    void concurrentColdDeserializationOfSelfRecursiveDeductionPolymorphicType() throws Exception {
        for (int iteration = 0; iteration < 5; iteration++) {
            try (ApplicationContext ctx = runContext()) {
                ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
                List<DeductionNode> results = runConcurrently(16, () -> mapper.readValue(DEDUCTION_JSON, DeductionNode.class));
                for (DeductionNode node : results) {
                    BranchNode root = assertInstanceOf(BranchNode.class, node);
                    assertEquals("a", assertInstanceOf(LeafNode.class, root.left()).value());
                    BranchNode right = assertInstanceOf(BranchNode.class, root.right());
                    assertEquals("b", assertInstanceOf(LeafNode.class, right.left()).value());
                    assertEquals("c", assertInstanceOf(LeafNode.class, right.right()).value());
                }
            }
        }
    }

    @Test
    void concurrentColdDeserializationOfSelfRecursiveNamedPolymorphicType() throws Exception {
        for (int iteration = 0; iteration < 5; iteration++) {
            try (ApplicationContext ctx = runContext()) {
                ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
                List<NamedNode> results = runConcurrently(16, () -> mapper.readValue(NAMED_JSON, NamedNode.class));
                for (NamedNode node : results) {
                    NamedBranch root = assertInstanceOf(NamedBranch.class, node);
                    assertEquals("a", assertInstanceOf(NamedLeaf.class, root.left()).value());
                    assertEquals("b", assertInstanceOf(NamedLeaf.class, root.right()).value());
                }
            }
        }
    }

    @Test
    void concurrentColdDeserializationOfMutuallyRecursiveBeans() throws Exception {
        String jsonA = "{\"name\":\"a1\",\"b\":{\"name\":\"b1\",\"a\":{\"name\":\"a2\",\"b\":null}}}";
        String jsonB = "{\"name\":\"b1\",\"a\":{\"name\":\"a1\",\"b\":{\"name\":\"b2\",\"a\":null}}}";
        for (int iteration = 0; iteration < 5; iteration++) {
            try (ApplicationContext ctx = runContext()) {
                ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
                List<Object> results = runIndexedConcurrently(16, i -> i % 2 == 0
                    ? mapper.readValue(jsonA, CycleA.class)
                    : mapper.readValue(jsonB, CycleB.class));
                for (int i = 0; i < results.size(); i++) {
                    if (i % 2 == 0) {
                        CycleA a = assertInstanceOf(CycleA.class, results.get(i));
                        assertEquals("a1", a.name());
                        assertNotNull(a.b());
                        assertEquals("b1", a.b().name());
                        assertNotNull(a.b().a());
                        assertEquals("a2", a.b().a().name());
                    } else {
                        CycleB b = assertInstanceOf(CycleB.class, results.get(i));
                        assertEquals("b1", b.name());
                        assertNotNull(b.a());
                        assertEquals("a1", b.a().name());
                        assertNotNull(b.a().b());
                        assertEquals("b2", b.a().b().name());
                    }
                }
            }
        }
    }

    @Test
    void concurrentColdSerializationOfMutuallyRecursiveBeans() throws Exception {
        CycleA sampleA = new CycleA("a1", new CycleB("b1", new CycleA("a2", null)));
        CycleB sampleB = new CycleB("b1", new CycleA("a1", new CycleB("b2", null)));
        for (int iteration = 0; iteration < 5; iteration++) {
            try (ApplicationContext ctx = runContext()) {
                ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
                List<String> results = runIndexedConcurrently(16, i -> i % 2 == 0
                    ? mapper.writeValueAsString(sampleA)
                    : mapper.writeValueAsString(sampleB));
                for (int i = 0; i < results.size(); i++) {
                    if (i % 2 == 0) {
                        assertTrue(results.get(i).contains("\"a2\""), results.get(i));
                    } else {
                        assertTrue(results.get(i).contains("\"b2\""), results.get(i));
                    }
                }
            }
        }
    }

    @Test
    void concurrentSubtypeAndSupertypeColdDeserialization() throws Exception {
        String leafJson = "{\"value\":\"only\"}";
        for (int iteration = 0; iteration < 5; iteration++) {
            try (ApplicationContext ctx = runContext()) {
                ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
                List<Object> results = runIndexedConcurrently(15, i -> switch (i % 3) {
                    case 0 -> mapper.readValue(DEDUCTION_JSON, DeductionNode.class);
                    case 1 -> mapper.readValue(DEDUCTION_JSON, BranchNode.class);
                    default -> mapper.readValue(leafJson, LeafNode.class);
                });
                for (int i = 0; i < results.size(); i++) {
                    switch (i % 3) {
                        case 0 -> assertInstanceOf(BranchNode.class, results.get(i));
                        case 1 -> assertEquals("a", assertInstanceOf(LeafNode.class, assertInstanceOf(BranchNode.class, results.get(i)).left()).value());
                        default -> assertEquals("only", assertInstanceOf(LeafNode.class, results.get(i)).value());
                    }
                }
            }
        }
    }

    @Test
    void crossRegistryCyclePropagatesDocumentBindingAndAvoidsIncompleteReads() throws Exception {
        String spec = "crossRegistryCycle";
        try (ApplicationContext ctx = runContext(spec)) {
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            SerdeRegistry registry = ctx.getBean(SerdeRegistry.class);
            CrossRegistryTriggerSerde.ACTIVE.set(true);
            try {
                List<CrossDeserOuter> results = runConcurrently(8, () ->
                    mapper.readValue("{\"trigger\":\"t\",\"tail\":\"ok\"}", CrossDeserOuter.class));
                for (CrossDeserOuter r : results) {
                    assertEquals("t", r.trigger().value());
                    assertEquals("ok", r.tail());
                }
            } finally {
                CrossRegistryTriggerSerde.ACTIVE.set(false);
            }

            // Both registries participated in a cycle containing a user serde; verify both beans are document-bound.
            Deserializer.DecoderContext decoderContext = registry.newDecoderContext(Object.class);
            registry.findDeserializer(CrossDeserOuter.class).createSpecific(decoderContext, Argument.of(CrossDeserOuter.class));
            assertTrue(DocumentContextTracker.isDocumentBound(decoderContext));

            Serializer.EncoderContext encoderContext = registry.newEncoderContext(Object.class);
            registry.findSerializer(CrossSerPeer.class).createSpecific(encoderContext, Argument.of(CrossSerPeer.class));
            assertTrue(DocumentContextTracker.isDocumentBound(encoderContext));
        }
    }

    @Test
    void oppositeOrderNestedRegistriesDoNotDeadlock() throws Exception {
        String spec = "oppositeOrderRegistries";
        OppositeOrderHolder.BARRIER.set(new CyclicBarrier(2));
        try (ApplicationContext ctx1 = runContext(spec);
             ApplicationContext ctx2 = runContext(spec)) {
            ObjectMapper mapper1 = ctx1.getBean(ObjectMapper.class);
            ObjectMapper mapper2 = ctx2.getBean(ObjectMapper.class);
            OppositeOrderHolder.MAPPER_A.set(mapper1);
            OppositeOrderHolder.MAPPER_B.set(mapper2);

            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<OppositeA> f1 = pool.submit(() -> mapper1.readValue("{\"trigger\":\"one\"}", OppositeA.class));
                Future<OppositeB> f2 = pool.submit(() -> mapper2.readValue("{\"trigger\":\"two\"}", OppositeB.class));
                assertEquals("one", f1.get(10, TimeUnit.SECONDS).trigger().value());
                assertEquals("two", f2.get(10, TimeUnit.SECONDS).trigger().value());
            } finally {
                pool.shutdownNow();
                OppositeOrderHolder.MAPPER_A.set(null);
                OppositeOrderHolder.MAPPER_B.set(null);
                OppositeOrderHolder.BARRIER.set(null);
            }
        }
    }

    @Test
    void customSerdeWaitingOnWorkerThreadForSameAndIndependentRegistryDoesNotDeadlock() throws Exception {
        String spec = "workerThreadLookup";
        try (ApplicationContext mainCtx = runContext(spec);
             ApplicationContext otherCtx = runContext(spec)) {
            ObjectMapper mainMapper = mainCtx.getBean(ObjectMapper.class);
            ObjectMapper otherMapper = otherCtx.getBean(ObjectMapper.class);
            WorkerLookupState.SAME_MAPPER.set(mainMapper);
            WorkerLookupState.OTHER_MAPPER.set(otherMapper);
            WorkerLookupState.SAME_RESULT.set(null);
            WorkerLookupState.OTHER_RESULT.set(null);
            try {
                WorkerLookupOuter result = mainMapper.readValue("{\"trigger\":\"go\"}", WorkerLookupOuter.class);
                assertEquals("go", result.trigger().value());
                assertEquals("same", WorkerLookupState.SAME_RESULT.get());
                assertEquals("other", WorkerLookupState.OTHER_RESULT.get());
            } finally {
                WorkerLookupState.SAME_MAPPER.set(null);
                WorkerLookupState.OTHER_MAPPER.set(null);
            }
        }
    }

    @Test
    void customSerdeWaitingOnWorkerForSharedUnwrappedChildAndSiblingSubtypeWithoutWarmupDoesNotDeadlock() throws Exception {
        String spec = "workerPreclaimedWithoutWarmup";
        try (ApplicationContext ctx = runContext(spec)) {
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            WorkerPreclaimedState.MAPPER.set(mapper);
            WorkerPreclaimedState.UNWRAPPED_WORKER_VALUE.set(null);
            WorkerPreclaimedState.SUBTYPE_WORKER_VALUE.set(null);
            try {
                // Worker-first lookup of a shared @JsonUnwrapped child with no prior warm-up on the outer thread.
                OuterWithSharedUnwrapped unwrappedResult = mapper.readValue(
                    "{\"childName\":\"hello\",\"trigger\":\"u\"}",
                    OuterWithSharedUnwrapped.class
                );
                assertEquals("hello", unwrappedResult.child().childName());
                assertEquals("u", unwrappedResult.trigger().value());
                assertEquals("from-worker-unwrapped", WorkerPreclaimedState.UNWRAPPED_WORKER_VALUE.get());

                // Worker-first lookup of a sibling polymorphic subtype with no prior warm-up on the outer thread.
                WorkerPreclaimedState.SUBTYPE_TRIGGERED.set(true);
                WorkerPolySuper polyResult = mapper.readValue(
                    "{\"type\":\"leaf\",\"label\":\"direct\"}",
                    WorkerPolySuper.class
                );
                assertEquals("direct", assertInstanceOf(WorkerPolyLeafA.class, polyResult).label());
                assertEquals("from-worker-subtype", WorkerPreclaimedState.SUBTYPE_WORKER_VALUE.get());
            } finally {
                WorkerPreclaimedState.MAPPER.set(null);
            }
        }
    }

    @Test
    void nestedMapperLookupDuringActiveWaveDoesNotCacheIncompleteCycleInSpecificSerdeCacheOrRuntimeTypeSerializer() throws Exception {
        String spec = "nestedCacheGuard";
        try (ApplicationContext ctx = runContext(spec)) {
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            NestedCacheState.MAPPER.set(mapper);
            NestedCacheState.FAIL_OUTER_ONCE.set(true);
            NestedCacheState.OBSERVED_NESTED.set(false);
            try {
                // First attempt: custom serde reads NestedCacheB via mapper during NestedCacheA's wave, then outer fails.
                assertThrows(SerdeException.class, () ->
                    mapper.readValue("{\"trigger\":\"t\",\"tail\":\"x\"}", NestedCacheA.class));
                assertTrue(NestedCacheState.OBSERVED_NESTED.get());

                // Second attempt succeeds; nested mapper read during wave must not leave incomplete NestedCacheB cached.
                NestedCacheA a = mapper.readValue("{\"trigger\":\"t\",\"tail\":\"ok\"}", NestedCacheA.class);
                assertEquals("ok", a.tail());

                // Subsequent read of NestedCacheB with a non-empty NestedCacheA list must work without NPE.
                NestedCacheB b = mapper.readValue("{\"items\":[{\"trigger\":\"t2\",\"tail\":\"nested\"}]}", NestedCacheB.class);
                assertEquals(1, b.items().size());
                assertEquals("nested", b.items().get(0).tail());

                // RuntimeTypeSerializer guard: pre-warm NestedSerSubHolder while NestedSerSub and NestedSerOuter
                // are still cold so its RuntimeTypeSerializer survives rollback of the failing NestedSerOuter wave.
                assertEquals("{}", mapper.writeValueAsString(new NestedSerSubHolder(null)));
                NestedCacheState.FAIL_SER_OUTER_ONCE.set(true);
                NestedSerOuter serOuter = new NestedSerOuter(new NestedSerTrigger("s"), "done");
                assertThrows(SerdeException.class, () -> mapper.writeValueAsString(serOuter));
                String serialized = mapper.writeValueAsString(serOuter);
                assertTrue(serialized.contains("\"done\""), serialized);
                String directPoly = mapper.writeValueAsString(
                    new NestedSerSubHolder(new NestedSerSub("v", List.of(new NestedSerOuter(new NestedSerTrigger("s2"), "tail2"))))
                );
                assertTrue(directPoly.contains("\"v\""), directPoly);
                assertTrue(directPoly.contains("\"tail2\""), directPoly);
            } finally {
                NestedCacheState.MAPPER.set(null);
                NestedCacheState.FAIL_OUTER_ONCE.set(false);
                NestedCacheState.FAIL_SER_OUTER_ONCE.set(false);
            }
        }
    }

    @Test
    void documentBindingPropagatesAcrossCyclesAndSubtypesWithoutOverBindingUnrelatedSiblings() throws Exception {
        String spec = "documentBinding";
        try (ApplicationContext ctx = runContext(spec)) {
            SerdeRegistry registry = ctx.getBean(SerdeRegistry.class);
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            // 1. Cyclic DeserBean: BoundCycleA -> BoundCycleB -> BoundCycleA, with UnboundLeaf sibling and late user serde on BoundCycleA.
            BoundCycleA cycleA = mapper.readValue(
                "{\"b\":{\"a\":null,\"label\":\"b\"},\"leaf\":{\"text\":\"l\"},\"token\":\"tok\"}",
                BoundCycleA.class
            );
            assertEquals("tok", cycleA.token().value());

            assertTrue(isDeserDocumentBound(registry, BoundCycleA.class), "BoundCycleA should be document-bound");
            assertTrue(isDeserDocumentBound(registry, BoundCycleB.class), "BoundCycleB should inherit document binding through cycle");
            assertFalse(isDeserDocumentBound(registry, UnboundLeaf.class), "Unrelated sibling UnboundLeaf must not be over-bound");

            // 2. Cyclic SerBean: BoundSerA -> BoundSerB -> BoundSerA, with late user serde on BoundSerA.
            String serJson = mapper.writeValueAsString(new BoundSerA(new BoundSerB(null, "b"), new BoundToken("tok")));
            assertTrue(serJson.contains("\"tok\""), serJson);
            assertTrue(isSerDocumentBound(registry, BoundSerA.class), "BoundSerA should be document-bound");
            assertTrue(isSerDocumentBound(registry, BoundSerB.class), "BoundSerB should inherit document binding through cycle");

            // 3. Subtype-first polymorphic DeserBean: BoundPolySub -> BoundPolySuper -> {BoundPolySub, UnboundPolyLeaf}.
            BoundPolySub sub = mapper.readValue(
                "{\"type\":\"bound\",\"parent\":null,\"token\":\"subtok\"}",
                BoundPolySub.class
            );
            assertEquals("subtok", sub.token().value());
            assertTrue(isDeserDocumentBound(registry, BoundPolySub.class), "BoundPolySub should be document-bound");
            assertTrue(isDeserDocumentBound(registry, BoundPolySuper.class), "BoundPolySuper should inherit document binding from BoundPolySub");
            assertFalse(isDeserDocumentBound(registry, UnboundPolyLeaf.class), "Unrelated sibling subtype UnboundPolyLeaf must not be over-bound");
        }
    }

    @Test
    void separateDecoderContextPropagatesDocumentBindingForColdAndWarmRetriedLookups() throws Exception {
        String spec = "separateContextBinding";
        SeparateContextState.FAIL_ONCE.set(true);
        try (ApplicationContext ctx = runContext(spec)) {
            SerdeRegistry registry = ctx.getBean(SerdeRegistry.class);
            SeparateContextState.REGISTRY.set(registry);
            try {
                // First attempt: SeparateCtxOuterSerde resolves SeparateCtxTarget via a separate DecoderContext,
                // then fails on the next property so SeparateCtxOuter rolls back.
                Deserializer.DecoderContext firstCtx = registry.newDecoderContext(Object.class);
                assertThrows(SerdeException.class, () ->
                    registry.findDeserializer(SeparateCtxOuter.class).createSpecific(firstCtx, Argument.of(SeparateCtxOuter.class)));

                // Warm target directly so the retry hits the published fast path in the separate DecoderContext.
                assertTrue(isDeserDocumentBound(registry, SeparateCtxTarget.class));

                // Second attempt hits warm SeparateCtxTarget through a separate DecoderContext; SeparateCtxOuter must still be bound.
                Deserializer.DecoderContext secondCtx = registry.newDecoderContext(Object.class);
                registry.findDeserializer(SeparateCtxOuter.class).createSpecific(secondCtx, Argument.of(SeparateCtxOuter.class));
                assertTrue(DocumentContextTracker.isDocumentBound(secondCtx));
                assertTrue(isDeserDocumentBound(registry, SeparateCtxOuter.class));
            } finally {
                SeparateContextState.REGISTRY.set(null);
            }
        }
    }

    @Test
    void failedInitializationRollsBackCleanlyAndAllowsRetry() throws Exception {
        String spec = "rollbackAndRetry";
        FlakyState.DESER_FAIL.set(true);
        FlakyState.SER_FAIL.set(true);
        FlakyState.CAUGHT_LEAF_ATTEMPTS.set(0);
        FlakyState.CAUGHT_HELPER_ATTEMPTS.set(0);
        FlakyState.CAUGHT_LEAF_FAIL_ONCE.set(true);
        FlakyState.CAUGHT_TRIGGER_ONCE.set(true);
        try (ApplicationContext ctx = runContext(spec)) {
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);

            // 1. Cyclic DeserBean transient failure + retry.
            assertThrows(SerdeException.class, () ->
                mapper.readValue("{\"b\":{\"a\":null},\"flaky\":\"v\"}", FlakyCycleA.class));
            FlakyState.DESER_FAIL.set(false);
            FlakyCycleA recoveredDeser = mapper.readValue("{\"b\":{\"a\":null},\"flaky\":\"v\"}", FlakyCycleA.class);
            assertEquals("v", recoveredDeser.flaky().value());
            assertNotNull(recoveredDeser.b());

            // 2. Cyclic SerBean transient failure + retry.
            assertThrows(SerdeException.class, () ->
                mapper.writeValueAsString(new FlakySerA(new FlakySerB(null), new FlakySerValue("v"))));
            FlakyState.SER_FAIL.set(false);
            String recoveredSer = mapper.writeValueAsString(new FlakySerA(new FlakySerB(null), new FlakySerValue("v")));
            assertTrue(recoveredSer.contains("\"v\""), recoveredSer);

            // 3. Caught nested failure on a pre-created polymorphic subtype rolls back cleanly, then parent retries it.
            CaughtPolySuper caughtResult = mapper.readValue(
                "{\"type\":\"leaf\",\"helper\":{\"note\":\"h\"},\"value\":\"ok\"}",
                CaughtPolySuper.class
            );
            assertEquals("ok", assertInstanceOf(CaughtPolyLeaf.class, caughtResult).value().value());
            assertEquals("h", assertInstanceOf(CaughtPolyLeaf.class, caughtResult).helper().note().value());
            assertEquals(2, FlakyState.CAUGHT_LEAF_ATTEMPTS.get(),
                "CaughtPolyLeaf should fail once inside try/catch and succeed once when parent initializes subtypes");
            assertEquals(2, FlakyState.CAUGHT_HELPER_ATTEMPTS.get(),
                "CaughtLeafHelper should be initialized once in the rolled-back attempt and once on retry");
            // Subsequent direct lookups reuse both published beans without re-initializing either.
            CaughtPolyLeaf directLeaf = mapper.readValue(
                "{\"type\":\"leaf\",\"helper\":{\"note\":\"h2\"},\"value\":\"direct\"}",
                CaughtPolyLeaf.class
            );
            assertEquals("direct", directLeaf.value().value());
            assertEquals(2, FlakyState.CAUGHT_LEAF_ATTEMPTS.get());
            CaughtLeafHelper directHelper = mapper.readValue("{\"note\":\"direct-helper\"}", CaughtLeafHelper.class);
            assertEquals("direct-helper", directHelper.note().value());
            assertEquals(2, FlakyState.CAUGHT_HELPER_ATTEMPTS.get(),
                "CaughtLeafHelper must be evicted from pendingIndex on rollback so the retry re-adds and publishes it");
        }
    }

    @Test
    void reentrantBaseReadDuringBasePropertyInitDecodesNonEmptyConcreteSubtype() throws Exception {
        String spec = "reentrantBaseSubtypeRead";
        try (ApplicationContext ctx = runContext(spec)) {
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            ReentrantBaseState.MAPPER.set(mapper);
            ReentrantBaseState.TRIGGER_ONCE.set(true);
            ReentrantBaseState.NESTED_LABEL.set(null);
            try {
                ReentrantBase outer = mapper.readValue(
                    "{\"type\":\"leaf\",\"label\":\"outer-value\"}",
                    ReentrantBase.class
                );
                assertEquals("outer-value", assertInstanceOf(ReentrantLeaf.class, outer).label());
                assertEquals("nested-value", ReentrantBaseState.NESTED_LABEL.get());
            } finally {
                ReentrantBaseState.MAPPER.set(null);
            }
        }
    }

    @Test
    void specializedJacksonMapperCreatedDuringFailingWaveSurvivesRollbackAndRetry() throws Exception {
        String spec = "specificMapperWave";
        try (ApplicationContext ctx = runContext(spec)) {
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            SpecificMapperWaveState.MAPPER.set(mapper);
            SpecificMapperWaveState.SAVED_DESER_MAPPER.set(null);
            SpecificMapperWaveState.SAVED_SER_MAPPER.set(null);
            SpecificMapperWaveState.FAIL_DESER_ONCE.set(true);
            SpecificMapperWaveState.FAIL_SER_ONCE.set(true);
            try {
                // Deserialization: createSpecific during a failing wave must not retain the rolled-back SpecJsonA.
                assertThrows(SerdeException.class, () ->
                    mapper.readValue("{\"trigger\":\"t\",\"tail\":\"x\"}", SpecJsonA.class));
                JsonMapper savedDeserMapper = SpecificMapperWaveState.SAVED_DESER_MAPPER.get();
                assertNotNull(savedDeserMapper);

                // Retry succeeds and publishes SpecJsonA.
                SpecJsonA recovered = mapper.readValue("{\"trigger\":\"t\",\"tail\":\"ok\"}", SpecJsonA.class);
                assertEquals("ok", recovered.tail());

                // Reusing the specialized mapper returned during the failed wave must decode a non-empty cyclic SpecJsonB.
                SpecJsonB decodedB = savedDeserMapper.readValue(
                    "{\"items\":[{\"trigger\":\"t2\",\"tail\":\"from-specific\"}],\"secret\":\"ignored\"}",
                    SpecJsonB.class
                );
                assertEquals(1, decodedB.items().size());
                assertEquals("from-specific", decodedB.items().get(0).tail());
                assertNull(decodedB.secret(), "Annotated Argument metadata on createSpecific must be preserved across deferral");

                // Serialization: createSpecific during a failing wave must not retain the rolled-back SpecJsonA serializer.
                SpecJsonA sampleA = new SpecJsonA(new SpecJsonTrigger("s"), "done");
                assertThrows(SerdeException.class, () -> mapper.writeValueAsString(sampleA));
                JsonMapper savedSerMapper = SpecificMapperWaveState.SAVED_SER_MAPPER.get();
                assertNotNull(savedSerMapper);

                // Retry succeeds and publishes SpecJsonA serializer.
                assertTrue(mapper.writeValueAsString(sampleA).contains("\"done\""));

                // Untyped write through the specialized mapper must both encode the cyclic SpecJsonA and honor the annotated Argument.
                String encodedB = savedSerMapper.writeValueAsString(
                    new SpecJsonB(List.of(new SpecJsonA(new SpecJsonTrigger("s2"), "ser-specific")), "omit-me")
                );
                assertTrue(encodedB.contains("\"ser-specific\""), encodedB);
                assertFalse(encodedB.contains("omit-me"), "Annotated Argument metadata on createSpecific must apply to untyped writes: " + encodedB);
            } finally {
                SpecificMapperWaveState.MAPPER.set(null);
                SpecificMapperWaveState.SAVED_DESER_MAPPER.set(null);
                SpecificMapperWaveState.SAVED_SER_MAPPER.set(null);
                SpecificMapperWaveState.FAIL_DESER_ONCE.set(false);
                SpecificMapperWaveState.FAIL_SER_ONCE.set(false);
            }
        }
    }

    @Test
    void derPropertyResetsDirectModesAndMergeDeserializerOnRetry() throws Exception {
        String spec = "derPropertyReset";
        SwitchablePropertyState.USE_DIRECT_AND_MERGE_FALLBACK.set(true);
        SwitchablePropertyState.FAIL_SECOND_PROPERTY.set(true);
        try (ApplicationContext ctx = runContext(spec)) {
            SerdeRegistry registry = ctx.getBean(SerdeRegistry.class);
            SerdeIntrospections introspections = ctx.getBean(SerdeIntrospections.class);
            DeserializationConfiguration deserConfig = ctx.getBean(DeserializationConfiguration.class);
            ObjectDeserializer objectDeserializer = ctx.getBean(ObjectDeserializer.class);

            Argument<RetryableMergeBean> arg = Argument.of(RetryableMergeBean.class);
            Deserializer.DecoderContext decoderContext = registry.newDecoderContext(Object.class);
            DeserBean<RetryableMergeBean> deserBean = new DeserBean<>(
                deserConfig,
                Map.of(),
                introspections.getDeserializableIntrospection(arg),
                decoderContext,
                objectDeserializer,
                null
            );
            ReentrantLock lock = new ReentrantLock();

            // Attempt 1: text uses DecoderValueKind.STRING, merged gets mergeDeserializer, then trigger throws.
            assertThrows(SerdeException.class, () -> deserBean.initialize(lock, decoderContext));
            assertFalse(deserBean.isInitialized());

            // Attempt 2: both properties switch to non-direct / UpdatingDeserializer; stale direct modes & mergeDeserializer must clear.
            SwitchablePropertyState.USE_DIRECT_AND_MERGE_FALLBACK.set(false);
            SwitchablePropertyState.FAIL_SECOND_PROPERTY.set(false);
            deserBean.initialize(lock, decoderContext);
            assertTrue(deserBean.isInitialized());

            DeserBean.DerProperty<RetryableMergeBean, Object> mergedProp = null;
            for (DeserBean.DerProperty<RetryableMergeBean, Object> property : deserBean.injectProperties.getProperties()) {
                if ("merged".equals(property.argument.getName())) {
                    mergedProp = property;
                }
            }
            assertNotNull(mergedProp);
            assertNull(mergedProp.mergeDeserializer, "Stale mergeDeserializer from failed attempt must be cleared on retry");

            // Deserialize to verify direct mode and mergeDeserializer were cleared and the retried deserializers run.
            ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
            JsonNode payload = mapper.readValue("{\"text\":\"hello\",\"merged\":{\"label\":\"updated\"},\"trigger\":\"ok\"}", JsonNode.class);
            @SuppressWarnings({"unchecked", "rawtypes"})
            Deserializer<Object> specific = new SpecificObjectDeserializer(false, (DeserBean) deserBean, null);
            @SuppressWarnings({"unchecked", "rawtypes"})
            RetryableMergeBean result = (RetryableMergeBean) specific.deserialize(
                JsonNodeDecoder.create(payload, LimitingStream.DEFAULT_LIMITS),
                decoderContext,
                (Argument) Argument.of(RetryableMergeBean.class)
            );
            assertEquals("custom:hello", result.getText().value());
            assertEquals("merged-into", result.getMerged().getLabel());
        }
    }

    @Test
    void selfRecursivePolymorphicSupertypeConstructsDeserBeanOnlyOnce() throws Exception {
        try (ApplicationContext ctx = runContext()) {
            SerdeIntrospections delegate = ctx.getBean(SerdeIntrospections.class);
            SerdeRegistry registry = ctx.getBean(SerdeRegistry.class);
            DeserializationConfiguration deserConfig = ctx.getBean(DeserializationConfiguration.class);
            SerdeConfiguration serdeConfig = ctx.getBean(SerdeConfiguration.class);

            AtomicInteger supertypeIntrospectionCount = new AtomicInteger();
            AtomicInteger branchIntrospectionCount = new AtomicInteger();
            AtomicInteger leafIntrospectionCount = new AtomicInteger();
            AtomicInteger recursiveSupertypeLookups = new AtomicInteger();
            SerdeIntrospections counting = (SerdeIntrospections) Proxy.newProxyInstance(
                SerdeIntrospections.class.getClassLoader(),
                new Class<?>[] {SerdeIntrospections.class},
                (InvocationHandler) (proxy, method, args) -> {
                    if ("getDeserializableIntrospection".equals(method.getName())
                        && args != null
                        && args.length == 1
                        && args[0] instanceof Argument<?> arg) {
                        if (arg.getType() == DeductionNode.class) {
                            supertypeIntrospectionCount.incrementAndGet();
                        } else if (arg.getType() == BranchNode.class) {
                            branchIntrospectionCount.incrementAndGet();
                        } else if (arg.getType() == LeafNode.class) {
                            leafIntrospectionCount.incrementAndGet();
                        }
                    }
                    return method.invoke(delegate, args);
                }
            );
            ObjectDeserializer instrumented = new ObjectDeserializer(counting, deserConfig, serdeConfig, null);
            Deserializer.DecoderContext routingContext = routingDecoderContext(
                registry.newDecoderContext(Object.class),
                instrumented,
                recursiveSupertypeLookups
            );
            DeserBean<DeductionNode> bean = instrumented.getDeserializableBean(Argument.of(DeductionNode.class), null, routingContext);
            assertNotNull(bean);
            assertEquals(1, supertypeIntrospectionCount.get(),
                "Self-recursive polymorphic supertype should only construct its DeserBean once");
            assertEquals(1, branchIntrospectionCount.get());
            assertEquals(1, leafIntrospectionCount.get());
            assertTrue(recursiveSupertypeLookups.get() >= 2,
                "BranchNode.left and BranchNode.right must route recursive DeductionNode lookups through the instrumented ObjectDeserializer");
        }
    }

    @SuppressWarnings("ReferenceEquality")
    private static Deserializer.DecoderContext routingDecoderContext(Deserializer.DecoderContext delegate,
                                                                     ObjectDeserializer instrumented,
                                                                     AtomicInteger recursiveSupertypeLookups) {
        return (Deserializer.DecoderContext) Proxy.newProxyInstance(
            Deserializer.DecoderContext.class.getClassLoader(),
            new Class<?>[] {Deserializer.DecoderContext.class},
            (proxy, method, args) -> {
                Object result = method.invoke(delegate, args);
                if ("findDeserializer".equals(method.getName()) && result instanceof ObjectDeserializer) {
                    if (args != null && args.length == 1 && args[0] instanceof Argument<?> arg && arg.getType() == DeductionNode.class) {
                        recursiveSupertypeLookups.incrementAndGet();
                    }
                    return instrumented;
                }
                if (result instanceof Deserializer.DecoderContext next) {
                    return next == delegate
                        ? proxy
                        : routingDecoderContext(next, instrumented, recursiveSupertypeLookups);
                }
                return result;
            }
        );
    }

    private static <T> boolean isDeserDocumentBound(SerdeRegistry registry, Class<T> type) throws SerdeException {
        Deserializer.DecoderContext ctx = registry.newDecoderContext(Object.class);
        registry.findDeserializer(type).createSpecific(ctx, Argument.of(type));
        return DocumentContextTracker.isDocumentBound(ctx);
    }

    private static <T> boolean isSerDocumentBound(SerdeRegistry registry, Class<T> type) throws SerdeException {
        Serializer.EncoderContext ctx = registry.newEncoderContext(Object.class);
        registry.findSerializer(type).createSpecific(ctx, Argument.of(type));
        return DocumentContextTracker.isDocumentBound(ctx);
    }

    private static <T> List<T> runConcurrently(int threads, Callable<T> task) throws Exception {
        return runIndexedConcurrently(threads, i -> task.call());
    }

    private static <T> List<T> runIndexedConcurrently(int threads, IndexedCallable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>(threads);
        try {
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    return task.call(index);
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            List<T> results = new ArrayList<>(threads);
            for (Future<T> future : futures) {
                results.add(future.get(15, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface IndexedCallable<T> {
        T call(int index) throws Exception;
    }

    // --- Polymorphic and mutually recursive model types ---

    @Serdeable
    @SerdeableGenerated(skip = true)
    @JsonTypeInfo(use = JsonTypeInfo.Id.DEDUCTION)
    @JsonSubTypes({
        @JsonSubTypes.Type(BranchNode.class),
        @JsonSubTypes.Type(LeafNode.class)
    })
    abstract static class DeductionNode {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class BranchNode extends DeductionNode {
        private final DeductionNode left;
        private final DeductionNode right;

        BranchNode(DeductionNode left, DeductionNode right) {
            this.left = left;
            this.right = right;
        }

        public DeductionNode left() {
            return left;
        }

        public DeductionNode right() {
            return right;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class LeafNode extends DeductionNode {
        private final String value;

        LeafNode(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = NamedBranch.class, name = "branch"),
        @JsonSubTypes.Type(value = NamedLeaf.class, name = "leaf")
    })
    abstract static class NamedNode {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class NamedBranch extends NamedNode {
        private final NamedNode left;
        private final NamedNode right;

        NamedBranch(NamedNode left, NamedNode right) {
            this.left = left;
            this.right = right;
        }

        public NamedNode left() {
            return left;
        }

        public NamedNode right() {
            return right;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class NamedLeaf extends NamedNode {
        private final String value;

        NamedLeaf(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record CycleA(String name, @Nullable CycleB b) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record CycleB(String name, @Nullable CycleA a) {
    }

    // --- Cross-registry cycle ---

    record CrossTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record CrossDeserOuter(CrossTrigger trigger, String tail) {
    }

    record CrossSerBackRef(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record CrossSerPeer(CrossSerBackRef backRef, BoundToken token) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "crossRegistryCycle")
    static class CrossRegistryTriggerSerde implements Deserializer<CrossTrigger> {
        static final AtomicBoolean ACTIVE = new AtomicBoolean();
        private final SerdeRegistry registry;

        CrossRegistryTriggerSerde(SerdeRegistry registry) {
            this.registry = registry;
        }

        @Override
        public Deserializer<CrossTrigger> createSpecific(DecoderContext context, Argument<? super CrossTrigger> type) throws SerdeException {
            if (ACTIVE.get()) {
                Serializer.EncoderContext enc = registry.newEncoderContext(Object.class);
                registry.findSerializer(CrossSerPeer.class).createSpecific(enc, Argument.of(CrossSerPeer.class));
            }
            return this;
        }

        @Override
        public CrossTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super CrossTrigger> type) throws IOException {
            return new CrossTrigger(decoder.decodeString());
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "crossRegistryCycle")
    static class CrossSerBackRefSerde implements Serializer<CrossSerBackRef> {
        private final SerdeRegistry registry;

        CrossSerBackRefSerde(SerdeRegistry registry) {
            this.registry = registry;
        }

        @Override
        public Serializer<CrossSerBackRef> createSpecific(EncoderContext context, Argument<? extends CrossSerBackRef> type) throws SerdeException {
            Deserializer.DecoderContext dec = registry.newDecoderContext(Object.class);
            registry.findDeserializer(CrossDeserOuter.class).createSpecific(dec, Argument.of(CrossDeserOuter.class));
            return this;
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends CrossSerBackRef> type, CrossSerBackRef value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    // --- Opposite-order nested registries ---

    static final class OppositeOrderHolder {
        static final AtomicReference<@Nullable ObjectMapper> MAPPER_A = new AtomicReference<>();
        static final AtomicReference<@Nullable ObjectMapper> MAPPER_B = new AtomicReference<>();
        static final AtomicReference<@Nullable CyclicBarrier> BARRIER = new AtomicReference<>();
    }

    record OppositeTriggerA(String value) {
    }

    record OppositeTriggerB(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record OppositeA(OppositeTriggerA trigger) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record OppositeB(OppositeTriggerB trigger) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "oppositeOrderRegistries")
    static class OppositeTriggerASerde implements Deserializer<OppositeTriggerA> {
        @Override
        public Deserializer<OppositeTriggerA> createSpecific(DecoderContext context, Argument<? super OppositeTriggerA> type) throws SerdeException {
            awaitOppositeBarrier();
            ObjectMapper other = OppositeOrderHolder.MAPPER_B.get();
            if (other != null) {
                try {
                    other.readValue("{\"name\":\"n\",\"b\":null}", CycleA.class);
                } catch (IOException e) {
                    throw new SerdeException("Opposite lookup failed", e);
                }
            }
            return this;
        }

        @Override
        public OppositeTriggerA deserialize(Decoder decoder, DecoderContext context, Argument<? super OppositeTriggerA> type) throws IOException {
            return new OppositeTriggerA(decoder.decodeString());
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "oppositeOrderRegistries")
    static class OppositeTriggerBSerde implements Deserializer<OppositeTriggerB> {
        @Override
        public Deserializer<OppositeTriggerB> createSpecific(DecoderContext context, Argument<? super OppositeTriggerB> type) throws SerdeException {
            awaitOppositeBarrier();
            ObjectMapper other = OppositeOrderHolder.MAPPER_A.get();
            if (other != null) {
                try {
                    other.readValue("{\"name\":\"n\",\"b\":null}", CycleA.class);
                } catch (IOException e) {
                    throw new SerdeException("Opposite lookup failed", e);
                }
            }
            return this;
        }

        @Override
        public OppositeTriggerB deserialize(Decoder decoder, DecoderContext context, Argument<? super OppositeTriggerB> type) throws IOException {
            return new OppositeTriggerB(decoder.decodeString());
        }
    }

    private static void awaitOppositeBarrier() throws SerdeException {
        CyclicBarrier barrier = OppositeOrderHolder.BARRIER.get();
        if (barrier != null) {
            try {
                barrier.await(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new SerdeException("Barrier wait failed", e);
            }
        }
    }

    // --- Worker-thread delegation (same and independent registries) ---

    static final class WorkerLookupState {
        static final AtomicReference<@Nullable ObjectMapper> SAME_MAPPER = new AtomicReference<>();
        static final AtomicReference<@Nullable ObjectMapper> OTHER_MAPPER = new AtomicReference<>();
        static final AtomicReference<@Nullable String> SAME_RESULT = new AtomicReference<>();
        static final AtomicReference<@Nullable String> OTHER_RESULT = new AtomicReference<>();
    }

    record WorkerTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record WorkerLookupOuter(WorkerTrigger trigger) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record WorkerLeaf(String value) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "workerThreadLookup")
    static class WorkerTriggerSerde implements Deserializer<WorkerTrigger> {
        @Override
        public Deserializer<WorkerTrigger> createSpecific(DecoderContext context, Argument<? super WorkerTrigger> type) throws SerdeException {
            ExecutorService worker = Executors.newFixedThreadPool(2);
            try {
                Future<String> same = worker.submit(() -> {
                    ObjectMapper mapper = WorkerLookupState.SAME_MAPPER.get();
                    return mapper == null ? "" : mapper.readValue("{\"value\":\"same\"}", WorkerLeaf.class).value();
                });
                Future<String> other = worker.submit(() -> {
                    ObjectMapper mapper = WorkerLookupState.OTHER_MAPPER.get();
                    return mapper == null ? "" : mapper.readValue("{\"value\":\"other\"}", WorkerLeaf.class).value();
                });
                WorkerLookupState.SAME_RESULT.set(same.get(10, TimeUnit.SECONDS));
                WorkerLookupState.OTHER_RESULT.set(other.get(10, TimeUnit.SECONDS));
            } catch (Exception e) {
                throw new SerdeException("Worker lookup failed", e);
            } finally {
                worker.shutdownNow();
            }
            return this;
        }

        @Override
        public WorkerTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super WorkerTrigger> type) throws IOException {
            return new WorkerTrigger(decoder.decodeString());
        }
    }

    // --- Worker-first shared @JsonUnwrapped and sibling polymorphic subtype without warm-up ---

    static final class WorkerPreclaimedState {
        static final AtomicReference<@Nullable ObjectMapper> MAPPER = new AtomicReference<>();
        static final AtomicReference<@Nullable String> UNWRAPPED_WORKER_VALUE = new AtomicReference<>();
        static final AtomicReference<@Nullable String> SUBTYPE_WORKER_VALUE = new AtomicReference<>();
        static final AtomicBoolean SUBTYPE_TRIGGERED = new AtomicBoolean();
    }

    record UnwrappedWorkerTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record SharedUnwrappedChild(String childName) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record OuterWithSharedUnwrapped(@JsonUnwrapped SharedUnwrappedChild child, UnwrappedWorkerTrigger trigger) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "workerPreclaimedWithoutWarmup")
    static class UnwrappedWorkerTriggerSerde implements Deserializer<UnwrappedWorkerTrigger> {
        @Override
        public Deserializer<UnwrappedWorkerTrigger> createSpecific(DecoderContext context, Argument<? super UnwrappedWorkerTrigger> type) throws SerdeException {
            ObjectMapper mapper = WorkerPreclaimedState.MAPPER.get();
            if (mapper != null) {
                ExecutorService worker = Executors.newSingleThreadExecutor();
                try {
                    Future<SharedUnwrappedChild> future = worker.submit(() ->
                        mapper.readValue("{\"childName\":\"from-worker-unwrapped\"}", SharedUnwrappedChild.class));
                    WorkerPreclaimedState.UNWRAPPED_WORKER_VALUE.set(future.get(10, TimeUnit.SECONDS).childName());
                } catch (Exception e) {
                    throw new SerdeException("Worker unwrapped lookup failed", e);
                } finally {
                    worker.shutdownNow();
                }
            }
            return this;
        }

        @Override
        public UnwrappedWorkerTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super UnwrappedWorkerTrigger> type) throws IOException {
            return new UnwrappedWorkerTrigger(decoder.decodeString());
        }
    }

    record SubtypeWorkerTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = WorkerPolyLeafA.class, name = "leaf")
    })
    abstract static class WorkerPolySuper {
        private @Nullable SubtypeWorkerTrigger trigger;

        public @Nullable SubtypeWorkerTrigger getTrigger() {
            return trigger;
        }

        public void setTrigger(@Nullable SubtypeWorkerTrigger trigger) {
            this.trigger = trigger;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class WorkerPolyLeafA extends WorkerPolySuper {
        private final String label;

        WorkerPolyLeafA(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "workerPreclaimedWithoutWarmup")
    static class SubtypeWorkerTriggerSerde implements Deserializer<SubtypeWorkerTrigger> {
        @Override
        public Deserializer<SubtypeWorkerTrigger> createSpecific(DecoderContext context, Argument<? super SubtypeWorkerTrigger> type) throws SerdeException {
            ObjectMapper mapper = WorkerPreclaimedState.MAPPER.get();
            if (mapper != null && WorkerPreclaimedState.SUBTYPE_TRIGGERED.compareAndSet(true, false)) {
                ExecutorService worker = Executors.newSingleThreadExecutor();
                try {
                    Future<WorkerPolyLeafA> future = worker.submit(() ->
                        mapper.readValue("{\"type\":\"leaf\",\"label\":\"from-worker-subtype\"}", WorkerPolyLeafA.class));
                    WorkerPreclaimedState.SUBTYPE_WORKER_VALUE.set(future.get(10, TimeUnit.SECONDS).label());
                } catch (Exception e) {
                    throw new SerdeException("Worker subtype lookup failed", e);
                } finally {
                    worker.shutdownNow();
                }
            }
            return this;
        }

        @Override
        public SubtypeWorkerTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super SubtypeWorkerTrigger> type) throws IOException {
            return new SubtypeWorkerTrigger(decoder.decodeString());
        }
    }

    // --- SpecificSerdeCache and RuntimeTypeSerializer active-wave guard ---

    static final class NestedCacheState {
        static final AtomicReference<@Nullable ObjectMapper> MAPPER = new AtomicReference<>();
        static final AtomicBoolean FAIL_OUTER_ONCE = new AtomicBoolean();
        static final AtomicBoolean FAIL_SER_OUTER_ONCE = new AtomicBoolean();
        static final AtomicBoolean OBSERVED_NESTED = new AtomicBoolean();
    }

    record NestedCacheTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record NestedCacheA(NestedCacheTrigger trigger, String tail) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record NestedCacheB(List<NestedCacheA> items) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "nestedCacheGuard")
    static class NestedCacheTriggerSerde implements Deserializer<NestedCacheTrigger> {
        @Override
        public Deserializer<NestedCacheTrigger> createSpecific(DecoderContext context, Argument<? super NestedCacheTrigger> type) throws SerdeException {
            ObjectMapper mapper = NestedCacheState.MAPPER.get();
            if (mapper != null) {
                try {
                    NestedCacheB emptyB = mapper.readValue("{\"items\":[]}", NestedCacheB.class);
                    if (emptyB.items().isEmpty()) {
                        NestedCacheState.OBSERVED_NESTED.set(true);
                    }
                } catch (IOException e) {
                    throw new SerdeException("Nested mapper read failed", e);
                }
                if (NestedCacheState.FAIL_OUTER_ONCE.compareAndSet(true, false)) {
                    throw new SerdeException("Simulated failure after nested mapper read");
                }
            }
            return this;
        }

        @Override
        public NestedCacheTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super NestedCacheTrigger> type) throws IOException {
            return new NestedCacheTrigger(decoder.decodeString());
        }
    }

    record NestedSerTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record NestedSerOuter(NestedSerTrigger trigger, String tail) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes(@JsonSubTypes.Type(value = NestedSerSub.class, name = "sub"))
    abstract static class NestedSerBase {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class NestedSerSub extends NestedSerBase {
        private final String value;
        private final List<NestedSerOuter> items;

        NestedSerSub(String value, List<NestedSerOuter> items) {
            this.value = value;
            this.items = items;
        }

        public String getValue() {
            return value;
        }

        public List<NestedSerOuter> getItems() {
            return items;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record NestedSerSubHolder(@Nullable NestedSerBase base) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "nestedCacheGuard")
    static class NestedSerTriggerSerde implements Serializer<NestedSerTrigger> {
        @Override
        public Serializer<NestedSerTrigger> createSpecific(EncoderContext context, Argument<? extends NestedSerTrigger> type) throws SerdeException {
            ObjectMapper mapper = NestedCacheState.MAPPER.get();
            if (mapper != null) {
                try {
                    mapper.writeValueAsString(new NestedSerSubHolder(new NestedSerSub("during-wave", List.of())));
                } catch (IOException e) {
                    throw new SerdeException("Nested mapper write failed", e);
                }
                if (NestedCacheState.FAIL_SER_OUTER_ONCE.compareAndSet(true, false)) {
                    throw new SerdeException("Simulated failure after nested mapper write");
                }
            }
            return this;
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends NestedSerTrigger> type, NestedSerTrigger value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    // --- Document-binding propagation ---

    record BoundToken(String value) {
    }

    // Intentionally NOT @Internal so DefaultSerdeRegistry treats it as a user serde that binds the document context.
    @Singleton
    @Requires(property = SPEC_NAME, value = "crossRegistryCycle")
    static class CrossBoundTokenSerializer implements Serializer<BoundToken> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends BoundToken> type, BoundToken value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    @Singleton
    @Requires(property = SPEC_NAME, value = "documentBinding")
    static class BoundTokenDeserializer implements Deserializer<BoundToken> {
        @Override
        public BoundToken deserialize(Decoder decoder, DecoderContext context, Argument<? super BoundToken> type) throws IOException {
            return new BoundToken(decoder.decodeString());
        }
    }

    @Singleton
    @Requires(property = SPEC_NAME, value = "documentBinding")
    static class BoundTokenSerializer implements Serializer<BoundToken> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends BoundToken> type, BoundToken value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record UnboundLeaf(String text) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record BoundCycleA(@Nullable BoundCycleB b, @Nullable UnboundLeaf leaf, BoundToken token) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record BoundCycleB(@Nullable BoundCycleA a, String label) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record BoundSerA(@Nullable BoundSerB b, BoundToken token) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record BoundSerB(@Nullable BoundSerA a, String label) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = BoundPolySub.class, name = "bound"),
        @JsonSubTypes.Type(value = UnboundPolyLeaf.class, name = "leaf")
    })
    abstract static class BoundPolySuper {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class BoundPolySub extends BoundPolySuper {
        private final @Nullable BoundPolySuper parent;
        private final BoundToken token;

        BoundPolySub(@Nullable BoundPolySuper parent, BoundToken token) {
            this.parent = parent;
            this.token = token;
        }

        public @Nullable BoundPolySuper parent() {
            return parent;
        }

        public BoundToken token() {
            return token;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class UnboundPolyLeaf extends BoundPolySuper {
        private final String label;

        UnboundPolyLeaf(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    // --- Separate DecoderContext binding propagation (cold & warm retry) ---

    static final class SeparateContextState {
        static final AtomicReference<@Nullable SerdeRegistry> REGISTRY = new AtomicReference<>();
        static final AtomicBoolean FAIL_ONCE = new AtomicBoolean();
    }

    record SeparateCtxTrigger(String value) {
    }

    record SeparateCtxTail(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record SeparateCtxTarget(BoundToken token) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record SeparateCtxOuter(SeparateCtxTrigger trigger, SeparateCtxTail tail) {
    }

    @Singleton
    @Requires(property = SPEC_NAME, value = "separateContextBinding")
    static class SeparateCtxBoundTokenDeserializer implements Deserializer<BoundToken> {
        @Override
        public BoundToken deserialize(Decoder decoder, DecoderContext context, Argument<? super BoundToken> type) throws IOException {
            return new BoundToken(decoder.decodeString());
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "separateContextBinding")
    static class SeparateCtxTriggerSerde implements Deserializer<SeparateCtxTrigger> {
        @Override
        public Deserializer<SeparateCtxTrigger> createSpecific(DecoderContext context, Argument<? super SeparateCtxTrigger> type) throws SerdeException {
            SerdeRegistry registry = SeparateContextState.REGISTRY.get();
            if (registry != null) {
                Deserializer.DecoderContext separateContext = registry.newDecoderContext(Object.class);
                registry.findDeserializer(SeparateCtxTarget.class)
                    .createSpecific(separateContext, Argument.of(SeparateCtxTarget.class));
            }
            return this;
        }

        @Override
        public SeparateCtxTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super SeparateCtxTrigger> type) throws IOException {
            return new SeparateCtxTrigger(decoder.decodeString());
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "separateContextBinding")
    static class SeparateCtxTailSerde implements Deserializer<SeparateCtxTail> {
        @Override
        public Deserializer<SeparateCtxTail> createSpecific(DecoderContext context, Argument<? super SeparateCtxTail> type) throws SerdeException {
            if (SeparateContextState.FAIL_ONCE.compareAndSet(true, false)) {
                throw new SerdeException("Simulated transient failure after separate-context lookup");
            }
            return this;
        }

        @Override
        public SeparateCtxTail deserialize(Decoder decoder, DecoderContext context, Argument<? super SeparateCtxTail> type) throws IOException {
            return new SeparateCtxTail(decoder.decodeString());
        }
    }

    // --- Rollback and retry ---

    static final class FlakyState {
        static final AtomicBoolean DESER_FAIL = new AtomicBoolean();
        static final AtomicBoolean SER_FAIL = new AtomicBoolean();
        static final AtomicBoolean CAUGHT_LEAF_FAIL_ONCE = new AtomicBoolean();
        static final AtomicBoolean CAUGHT_TRIGGER_ONCE = new AtomicBoolean();
        static final AtomicInteger CAUGHT_LEAF_ATTEMPTS = new AtomicInteger();
        static final AtomicInteger CAUGHT_HELPER_ATTEMPTS = new AtomicInteger();
    }

    record FlakyDeserValue(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record FlakyCycleA(@Nullable FlakyCycleB b, FlakyDeserValue flaky) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record FlakyCycleB(@Nullable FlakyCycleA a) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "rollbackAndRetry")
    static class FlakyDeserValueSerde implements Deserializer<FlakyDeserValue> {
        @Override
        public Deserializer<FlakyDeserValue> createSpecific(DecoderContext context, Argument<? super FlakyDeserValue> type) throws SerdeException {
            if (FlakyState.DESER_FAIL.get()) {
                throw new SerdeException("Transient deserialization init failure");
            }
            return this;
        }

        @Override
        public FlakyDeserValue deserialize(Decoder decoder, DecoderContext context, Argument<? super FlakyDeserValue> type) throws IOException {
            return new FlakyDeserValue(decoder.decodeString());
        }
    }

    record FlakySerValue(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record FlakySerA(@Nullable FlakySerB b, FlakySerValue flaky) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record FlakySerB(@Nullable FlakySerA a) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "rollbackAndRetry")
    static class FlakySerValueSerde implements Serializer<FlakySerValue> {
        @Override
        public Serializer<FlakySerValue> createSpecific(EncoderContext context, Argument<? extends FlakySerValue> type) throws SerdeException {
            if (FlakyState.SER_FAIL.get()) {
                throw new SerdeException("Transient serialization init failure");
            }
            return this;
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends FlakySerValue> type, FlakySerValue value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    record CaughtLeafValue(String value) {
    }

    record CaughtTriggerValue(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = CaughtPolyLeaf.class, name = "leaf")
    })
    abstract static class CaughtPolySuper {
        private @Nullable CaughtTriggerValue trigger;

        public @Nullable CaughtTriggerValue getTrigger() {
            return trigger;
        }

        public void setTrigger(@Nullable CaughtTriggerValue trigger) {
            this.trigger = trigger;
        }
    }

    record CaughtHelperValue(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record CaughtLeafHelper(CaughtHelperValue note) {
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "rollbackAndRetry")
    static class CaughtHelperValueSerde implements Deserializer<CaughtHelperValue> {
        @Override
        public Deserializer<CaughtHelperValue> createSpecific(DecoderContext context, Argument<? super CaughtHelperValue> type) {
            FlakyState.CAUGHT_HELPER_ATTEMPTS.incrementAndGet();
            return this;
        }

        @Override
        public CaughtHelperValue deserialize(Decoder decoder, DecoderContext context, Argument<? super CaughtHelperValue> type) throws IOException {
            return new CaughtHelperValue(decoder.decodeString());
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class CaughtPolyLeaf extends CaughtPolySuper {
        private final CaughtLeafHelper helper;
        private final CaughtLeafValue value;

        CaughtPolyLeaf(CaughtLeafHelper helper, CaughtLeafValue value) {
            this.helper = helper;
            this.value = value;
        }

        public CaughtLeafHelper helper() {
            return helper;
        }

        public CaughtLeafValue value() {
            return value;
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "rollbackAndRetry")
    static class CaughtLeafValueSerde implements Deserializer<CaughtLeafValue> {
        @Override
        public Deserializer<CaughtLeafValue> createSpecific(DecoderContext context, Argument<? super CaughtLeafValue> type) throws SerdeException {
            FlakyState.CAUGHT_LEAF_ATTEMPTS.incrementAndGet();
            if (FlakyState.CAUGHT_LEAF_FAIL_ONCE.compareAndSet(true, false)) {
                throw new SerdeException("Transient caught-leaf failure");
            }
            return this;
        }

        @Override
        public CaughtLeafValue deserialize(Decoder decoder, DecoderContext context, Argument<? super CaughtLeafValue> type) throws IOException {
            return new CaughtLeafValue(decoder.decodeString());
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "rollbackAndRetry")
    static class CaughtTriggerValueSerde implements Deserializer<CaughtTriggerValue> {
        @Override
        public Deserializer<CaughtTriggerValue> createSpecific(DecoderContext context, Argument<? super CaughtTriggerValue> type) throws SerdeException {
            if (FlakyState.CAUGHT_TRIGGER_ONCE.compareAndSet(true, false)) {
                try {
                    context.findDeserializer(CaughtPolyLeaf.class)
                        .createSpecific(context, Argument.of(CaughtPolyLeaf.class));
                    throw new AssertionError("Expected transient failure on CaughtPolyLeaf");
                } catch (SerdeException expected) {
                    assertTrue(expected.getMessage().contains("Transient caught-leaf failure"));
                }
            }
            return this;
        }

        @Override
        public CaughtTriggerValue deserialize(Decoder decoder, DecoderContext context, Argument<? super CaughtTriggerValue> type) throws IOException {
            return new CaughtTriggerValue(decoder.decodeString());
        }
    }

    // --- DerProperty direct-mode and mergeDeserializer reset on retry ---

    static final class SwitchablePropertyState {
        static final AtomicBoolean USE_DIRECT_AND_MERGE_FALLBACK = new AtomicBoolean();
        static final AtomicBoolean FAIL_SECOND_PROPERTY = new AtomicBoolean();
    }

    record SwitchableText(String value) {
    }

    record RetryTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class MergeTarget {
        private String label;

        MergeTarget() {
        }

        MergeTarget(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class RetryableMergeBean {
        private SwitchableText text;
        @JsonMerge
        private MergeTarget merged = new MergeTarget("initial");
        private RetryTrigger trigger;

        public SwitchableText getText() {
            return text;
        }

        public void setText(SwitchableText text) {
            this.text = text;
        }

        public MergeTarget getMerged() {
            return merged;
        }

        public void setMerged(MergeTarget merged) {
            this.merged = merged;
        }

        public RetryTrigger getTrigger() {
            return trigger;
        }

        public void setTrigger(RetryTrigger trigger) {
            this.trigger = trigger;
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "derPropertyReset")
    static class SwitchableTextDeserializer implements Deserializer<SwitchableText> {
        @Override
        public Deserializer<SwitchableText> createSpecific(DecoderContext context, Argument<? super SwitchableText> type) {
            if (SwitchablePropertyState.USE_DIRECT_AND_MERGE_FALLBACK.get()) {
                return new DirectSwitchableTextDeserializer();
            }
            return new CustomSwitchableTextDeserializer();
        }

        @Override
        public SwitchableText deserialize(Decoder decoder, DecoderContext context, Argument<? super SwitchableText> type) throws IOException {
            return new SwitchableText("custom:" + decoder.decodeString());
        }
    }

    private static final class DirectSwitchableTextDeserializer implements Deserializer<SwitchableText>, DecoderValueKind.Provider {
        @Override
        public DecoderValueKind decoderValueKind() {
            return DecoderValueKind.STRING;
        }

        @Override
        public SwitchableText deserialize(Decoder decoder, DecoderContext context, Argument<? super SwitchableText> type) throws IOException {
            return new SwitchableText(decoder.decodeString());
        }
    }

    private static final class CustomSwitchableTextDeserializer implements Deserializer<SwitchableText> {
        @Override
        public SwitchableText deserialize(Decoder decoder, DecoderContext context, Argument<? super SwitchableText> type) throws IOException {
            return new SwitchableText("custom:" + decoder.decodeString());
        }
    }

    @Prototype
    @Internal
    @Requires(property = SPEC_NAME, value = "derPropertyReset")
    static class SwitchableMergeTargetDeserializer implements Deserializer<MergeTarget> {
        @Override
        public Deserializer<MergeTarget> createSpecific(DecoderContext context, Argument<? super MergeTarget> type) {
            if (SwitchablePropertyState.USE_DIRECT_AND_MERGE_FALLBACK.get()) {
                return (decoder, ctx, arg) -> {
                    decoder.skipValue();
                    return new MergeTarget("non-updating");
                };
            }
            return new io.micronaut.serde.UpdatingDeserializer<>() {
                @Override
                public MergeTarget deserialize(Decoder decoder, DecoderContext ctx, Argument<? super MergeTarget> arg) throws IOException {
                    decoder.skipValue();
                    return new MergeTarget("updating");
                }

                @Override
                public void deserializeInto(Decoder decoder, DecoderContext ctx, Argument<? super MergeTarget> arg, MergeTarget value) throws IOException {
                    decoder.skipValue();
                    value.setLabel("merged-into");
                }
            };
        }

        @Override
        public MergeTarget deserialize(Decoder decoder, DecoderContext context, Argument<? super MergeTarget> type) throws IOException {
            decoder.skipValue();
            return new MergeTarget("fallback");
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "derPropertyReset")
    static class RetryTriggerDeserializer implements Deserializer<RetryTrigger> {
        @Override
        public Deserializer<RetryTrigger> createSpecific(DecoderContext context, Argument<? super RetryTrigger> type) throws SerdeException {
            if (SwitchablePropertyState.FAIL_SECOND_PROPERTY.get()) {
                throw new SerdeException("Simulated failure after first properties initialized");
            }
            return this;
        }

        @Override
        public RetryTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super RetryTrigger> type) throws IOException {
            return new RetryTrigger(decoder.decodeString());
        }
    }

    // --- Reentrant Base read from Base property createSpecific ---

    static final class ReentrantBaseState {
        static final AtomicReference<@Nullable ObjectMapper> MAPPER = new AtomicReference<>();
        static final AtomicBoolean TRIGGER_ONCE = new AtomicBoolean();
        static final AtomicReference<@Nullable String> NESTED_LABEL = new AtomicReference<>();
    }

    record ReentrantBaseTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = ReentrantLeaf.class, name = "leaf")
    })
    abstract static class ReentrantBase {
        private @Nullable ReentrantBaseTrigger trigger;

        public @Nullable ReentrantBaseTrigger getTrigger() {
            return trigger;
        }

        public void setTrigger(@Nullable ReentrantBaseTrigger trigger) {
            this.trigger = trigger;
        }
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static final class ReentrantLeaf extends ReentrantBase {
        private final String label;

        ReentrantLeaf(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "reentrantBaseSubtypeRead")
    static class ReentrantBaseTriggerSerde implements Deserializer<ReentrantBaseTrigger> {
        @Override
        public Deserializer<ReentrantBaseTrigger> createSpecific(DecoderContext context, Argument<? super ReentrantBaseTrigger> type) throws SerdeException {
            ObjectMapper mapper = ReentrantBaseState.MAPPER.get();
            if (mapper != null && ReentrantBaseState.TRIGGER_ONCE.compareAndSet(true, false)) {
                try {
                    ReentrantBase nested = mapper.readValue("{\"type\":\"leaf\",\"label\":\"nested-value\"}", ReentrantBase.class);
                    ReentrantBaseState.NESTED_LABEL.set(((ReentrantLeaf) nested).label());
                } catch (IOException e) {
                    throw new SerdeException("Reentrant Base read failed", e);
                }
            }
            return this;
        }

        @Override
        public ReentrantBaseTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super ReentrantBaseTrigger> type) throws IOException {
            return new ReentrantBaseTrigger(decoder.decodeString());
        }
    }

    // --- Specialized JacksonJsonMapper created during a failing wave ---

    static final class SpecificMapperWaveState {
        static final AtomicReference<@Nullable ObjectMapper> MAPPER = new AtomicReference<>();
        static final AtomicReference<@Nullable JsonMapper> SAVED_DESER_MAPPER = new AtomicReference<>();
        static final AtomicReference<@Nullable JsonMapper> SAVED_SER_MAPPER = new AtomicReference<>();
        static final AtomicBoolean FAIL_DESER_ONCE = new AtomicBoolean();
        static final AtomicBoolean FAIL_SER_ONCE = new AtomicBoolean();
    }

    record SpecJsonTrigger(String value) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record SpecJsonA(SpecJsonTrigger trigger, String tail) {
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    record SpecJsonB(List<SpecJsonA> items, @Nullable String secret) {
    }

    private static Argument<SpecJsonB> annotatedSpecJsonBArgument() {
        MutableAnnotationMetadata metadata = new MutableAnnotationMetadata();
        metadata.addAnnotation(SerdeConfig.SerIgnored.class.getName(), Map.of("value", new String[] {"secret"}));
        return Argument.of(SpecJsonB.class, "specJsonB", metadata);
    }

    @Singleton
    @Internal
    @Requires(property = SPEC_NAME, value = "specificMapperWave")
    static class SpecJsonTriggerSerde implements Deserializer<SpecJsonTrigger>, Serializer<SpecJsonTrigger> {
        @Override
        public Deserializer<SpecJsonTrigger> createSpecific(DecoderContext context, Argument<? super SpecJsonTrigger> type) throws SerdeException {
            ObjectMapper mapper = SpecificMapperWaveState.MAPPER.get();
            if (mapper != null && SpecificMapperWaveState.SAVED_DESER_MAPPER.get() == null) {
                JsonMapper specific = mapper.createSpecific(annotatedSpecJsonBArgument());
                SpecificMapperWaveState.SAVED_DESER_MAPPER.set(specific);
                try {
                    specific.readValue("{\"items\":[]}", SpecJsonB.class);
                } catch (IOException e) {
                    throw new SerdeException("In-wave read through specific mapper failed", e);
                }
                if (SpecificMapperWaveState.FAIL_DESER_ONCE.compareAndSet(true, false)) {
                    throw new SerdeException("Simulated failure after Jackson createSpecific during deser wave");
                }
            }
            return this;
        }

        @Override
        public Serializer<SpecJsonTrigger> createSpecific(EncoderContext context, Argument<? extends SpecJsonTrigger> type) throws SerdeException {
            ObjectMapper mapper = SpecificMapperWaveState.MAPPER.get();
            if (mapper != null && SpecificMapperWaveState.SAVED_SER_MAPPER.get() == null) {
                JsonMapper specific = mapper.createSpecific(annotatedSpecJsonBArgument());
                SpecificMapperWaveState.SAVED_SER_MAPPER.set(specific);
                try {
                    specific.writeValueAsString(new SpecJsonB(List.of(), null));
                } catch (IOException e) {
                    throw new SerdeException("In-wave write through specific mapper failed", e);
                }
                if (SpecificMapperWaveState.FAIL_SER_ONCE.compareAndSet(true, false)) {
                    throw new SerdeException("Simulated failure after Jackson createSpecific during ser wave");
                }
            }
            return this;
        }

        @Override
        public SpecJsonTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super SpecJsonTrigger> type) throws IOException {
            return new SpecJsonTrigger(decoder.decodeString());
        }

        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends SpecJsonTrigger> type, SpecJsonTrigger value) throws IOException {
            encoder.encodeString(value.value());
        }
    }
}
