package io.micronaut.serde.cbor

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.annotation.Internal
import io.micronaut.core.type.Argument
import io.micronaut.inject.annotation.MutableAnnotationMetadata
import io.micronaut.json.JsonMapper
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.Decoder
import io.micronaut.serde.Deserializer
import io.micronaut.serde.Encoder
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.Serde
import io.micronaut.serde.SerdeIntrospections
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.Serializer
import io.micronaut.serde.UpdatingDeserializer
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.annotation.SerdeableGenerated
import io.micronaut.serde.cbor.data.Book
import io.micronaut.serde.config.DeserializationConfiguration
import io.micronaut.serde.config.SerdeConfiguration
import io.micronaut.serde.config.SerializationConfiguration
import io.micronaut.serde.config.annotation.SerdeConfig
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.inject.Singleton
import spock.lang.Specification

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@MicronautTest
class CborSerdeCacheSpec extends Specification {

    @Inject
    CborObjectMapper cborMapper

    def "the serdes of types without annotations are created once"() {
        given:
        def mapper = cborMapper.cloneWithViewClass(Object)
        def type = Argument.of(Book)
        def annotated = Argument.of(Book, 'book', new MutableAnnotationMetadata().tap {
            addAnnotation('io.micronaut.serde.annotation.Serdeable', [:])
        })

        when:
        def first = mapper.writeValueAsBytes(type, new Book("The Stand", 454))
        def second = mapper.writeValueAsBytes(new Book("It", 1138))
        def read = mapper.readValue(first, type)
        def readAgain = mapper.readValue(second, type)
        mapper.readValue(first, annotated)
        mapper.writeValueAsBytes(annotated, new Book("Carrie", 199))

        then:
        read == new Book("The Stand", 454)
        readAgain == new Book("It", 1138)
        mapper.@serdeCache.@serializers.size() == 1
        mapper.@serdeCache.@deserializers.size() == 1
    }

    def "createSpecific during a failing initialization wave does not retain a rolled-back cyclic bean"() {
        given:
        def ctx = ApplicationContext.run([
            'spec.name': 'cborSpecificMapperWave',
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def mapper = ctx.getBean(CborObjectMapper)
        def sampleA = new CborWaveA(trigger: new CborWaveTrigger(value: 't'), tail: 'ok')
        def sampleB = new CborWaveB(items: [new CborWaveA(trigger: new CborWaveTrigger(value: 't2'), tail: 'from-cbor-specific')], secret: 'omit-me')
        // Pre-encode valid CBOR bytes using a plain map so the test reads real CBOR payloads without warming CborWaveA/B.
        byte[] aBytes = mapper.writeValueAsBytes([trigger: 't', tail: 'ok'])
        byte[] bBytes = mapper.writeValueAsBytes([items: [[trigger: 't2', tail: 'from-cbor-specific']], secret: 'ignored'])
        byte[] emptyBBytes = mapper.writeValueAsBytes([items: []])

        CborWaveState.MAPPER.set(mapper)
        CborWaveState.EMPTY_B_BYTES.set(emptyBBytes)
        CborWaveState.SAVED_DESER_MAPPER.set(null)
        CborWaveState.SAVED_SER_MAPPER.set(null)
        CborWaveState.FAIL_DESER_ONCE.set(true)
        CborWaveState.FAIL_SER_ONCE.set(true)

        when: 'cold deserialization triggers createSpecific(CborWaveB) then fails and rolls back'
        mapper.readValue(aBytes, CborWaveA)

        then:
        thrown(SerdeException)
        def savedDeser = CborWaveState.SAVED_DESER_MAPPER.get()
        savedDeser != null

        when: 'retry succeeds and the saved specialized mapper reads a non-empty cyclic CborWaveB'
        def recoveredA = mapper.readValue(aBytes, CborWaveA)
        def decodedB = savedDeser.readValue(bBytes, CborWaveB)

        then:
        recoveredA.tail == 'ok'
        decodedB.items.size() == 1
        decodedB.items[0].tail == 'from-cbor-specific'
        decodedB.secret == null

        when: 'cold serialization triggers createSpecific(CborWaveB) then fails and rolls back'
        mapper.writeValueAsBytes(sampleA)

        then:
        thrown(SerdeException)
        def savedSer = CborWaveState.SAVED_SER_MAPPER.get()
        savedSer != null

        when: 'retry succeeds and the saved specialized mapper writes a non-empty cyclic CborWaveB via the untyped overload'
        byte[] retriedABytes = mapper.writeValueAsBytes(sampleA)
        byte[] encodedBBytes = savedSer.writeValueAsBytes(sampleB)
        def roundTrippedB = mapper.readValue(encodedBBytes, CborWaveB)

        then:
        retriedABytes.length > 0
        roundTrippedB.items.size() == 1
        roundTrippedB.items[0].tail == 'from-cbor-specific'
        roundTrippedB.secret == null

        cleanup:
        CborWaveState.MAPPER.set(null)
        CborWaveState.EMPTY_B_BYTES.set(null)
        CborWaveState.SAVED_DESER_MAPPER.set(null)
        CborWaveState.SAVED_SER_MAPPER.set(null)
        CborWaveState.FAIL_DESER_ONCE.set(false)
        CborWaveState.FAIL_SER_ONCE.set(false)
        ctx.close()
    }

    def "deferred createSpecific uses the mapper registry when it overrides the document context"() {
        given:
        def ctx = ApplicationContext.run([
            'spec.name': 'cborDeferredRegistryOverride',
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def baseRegistry = ctx.getBean(SerdeRegistry)
        def overridingRegistry = new OverridingCborRegistry(baseRegistry)
        def overridingMapper = new CborObjectMapper(
            overridingRegistry,
            ctx.getBean(SerdeConfiguration),
            ctx.getBean(SerdeCborConfiguration)
        )
        byte[] holderBytes = overridingMapper.writeValueAsBytes([trigger: 'go'])
        byte[] rawStringX = overridingMapper.writeValueAsBytes('x')
        byte[] rawStringY = overridingMapper.writeValueAsBytes('y')
        byte[] rawStringZ = overridingMapper.writeValueAsBytes('z')
        byte[] rawStringR3 = overridingMapper.writeValueAsBytes('r3')
        byte[] rawStringR4 = overridingMapper.writeValueAsBytes('r4')
        byte[] rawStringR5 = overridingMapper.writeValueAsBytes('r5')
        CborOverrideWaveState.MAPPER.set(overridingMapper)
        CborOverrideWaveState.SPECIFIC.set(null)
        CborOverrideWaveState.SPECIFIC_REGISTRY_ONLY.set(null)

        when: 'createSpecific is deferred during an active initialization wave'
        overridingMapper.readValue(holderBytes, CborOverrideWaveHolder)
        JsonMapper specific = CborOverrideWaveState.SPECIFIC.get()
        JsonMapper registryOnly = CborOverrideWaveState.SPECIFIC_REGISTRY_ONLY.get()

        then:
        specific != null
        overridingMapper.readValue(specific.writeValueAsBytes(new CborOverrideTarget(name: 'a')), String) == 'overridden:a'
        overridingMapper.readValue(specific.writeValueAsBytes(new CborOverrideTarget(name: 'b')), String) == 'overridden:b'
        overridingRegistry.serializerLookups.get() == 2
        specific.readValue(rawStringX, CborOverrideTarget).name == 'overridden-read:x'
        specific.readValue(rawStringZ, CborOverrideTarget).name == 'overridden-read:z'
        overridingRegistry.deserializerLookups.get() == 2
        specific.@serdeCache.size() == 0
        specific.writeValueToTree(new CborOverrideTarget(name: 'tree')).getStringValue() == 'overridden:tree'
        specific.readValueFromTree(JsonNode.createStringNode('t'), CborOverrideTarget).name == 'overridden-read:t'
        overridingRegistry.serializerLookups.get() == 3
        overridingRegistry.deserializerLookups.get() == 3

        when: 'updating an existing instance through the deferred specific mapper'
        def existing = new CborOverrideTarget(name: 'before')
        ((ObjectMapper) specific).updateValue(existing, Argument.of(CborOverrideTarget), rawStringY)

        then:
        existing.name == 'overridden-update:y'
        overridingRegistry.deserializerLookups.get() == 4
        overridingMapper.writeValueToTree(new CborOverrideTarget(name: 'plain')).get('name').getStringValue() == 'plain'

        when: 'using a deferred specific mapper when the document context throws SerdeException on lookup'
        def existingRegistryOnly = new CborRegistryOnlyTarget(name: 'before')
        byte[] regBytes1 = registryOnly.writeValueAsBytes(new CborRegistryOnlyTarget(name: 'r1'))
        byte[] regBytes2 = registryOnly.writeValueAsBytes(new CborRegistryOnlyTarget(name: 'r2'))
        def regIn1 = registryOnly.readValue(rawStringR3, CborRegistryOnlyTarget)
        def regIn2 = registryOnly.readValue(rawStringR4, CborRegistryOnlyTarget)
        int regSerLookupsBeforeTree = overridingRegistry.registryOnlySerializerLookups.get()
        int regDeserLookupsBeforeTree = overridingRegistry.registryOnlyDeserializerLookups.get()
        def regTreeOut = registryOnly.writeValueToTree(new CborRegistryOnlyTarget(name: 'tree'))
        def regTreeIn = registryOnly.readValueFromTree(JsonNode.createStringNode('rt'), CborRegistryOnlyTarget)
        ((ObjectMapper) registryOnly).updateValue(existingRegistryOnly, Argument.of(CborRegistryOnlyTarget), rawStringR5)

        then:
        registryOnly != null
        overridingMapper.readValue(regBytes1, String) == 'registry-only:r1'
        overridingMapper.readValue(regBytes2, String) == 'registry-only:r2'
        regSerLookupsBeforeTree == 2
        regIn1.name == 'registry-only-read:r3'
        regIn2.name == 'registry-only-read:r4'
        regDeserLookupsBeforeTree == 2
        regTreeOut.getStringValue() == 'registry-only:tree'
        regTreeIn.name == 'registry-only-read:rt'
        existingRegistryOnly.name == 'registry-only-update:r5'
        overridingRegistry.registryOnlySerializerLookups.get() == 3
        overridingRegistry.registryOnlyDeserializerLookups.get() == 4
        registryOnly.@serdeCache.size() == 0

        cleanup:
        CborOverrideWaveState.MAPPER.set(null)
        CborOverrideWaveState.SPECIFIC.set(null)
        CborOverrideWaveState.SPECIFIC_REGISTRY_ONLY.set(null)
        ctx.close()
    }

    def "deferred createSpecific falls back to document context like eager createSpecific when mapper registry throws"() {
        given:
        def ctx = ApplicationContext.run([
            'spec.name': 'cborDeferredRegistryFallback',
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def baseRegistry = ctx.getBean(SerdeRegistry)
        def throwingRegistry = new ThrowingCborRegistry(baseRegistry)
        def throwingMapper = new CborObjectMapper(
            throwingRegistry,
            ctx.getBean(SerdeConfiguration),
            ctx.getBean(SerdeCborConfiguration)
        )
        byte[] holderBytes = throwingMapper.writeValueAsBytes([trigger: 'go'])
        byte[] betaBytes = throwingMapper.writeValueAsBytes([name: 'beta'])
        byte[] betaWithSecretBytes = throwingMapper.writeValueAsBytes([name: 'beta', secret: 'hidden'])
        byte[] gammaBytes = throwingMapper.writeValueAsBytes([name: 'gamma'])
        byte[] c2Bytes = throwingMapper.writeValueAsBytes([name: 'c2'])
        byte[] c3Bytes = throwingMapper.writeValueAsBytes([name: 'c3'])
        CborFallbackWaveState.MAPPER.set(throwingMapper)
        CborFallbackWaveState.LOOKUP_FAIL.set(null)
        CborFallbackWaveState.CREATE_SPECIFIC_FAIL.set(null)
        CborFallbackWaveState.IO_FAIL.set(null)

        when: 'specializing the same types outside an initialization wave (eager) and inside one (deferred)'
        JsonMapper eagerLookupFail = throwingMapper.createSpecific(Argument.of(CborFallbackTarget))
        JsonMapper eagerCreateFail = throwingMapper.createSpecific(Argument.of(CborCreateSpecificFailTarget))
        JsonMapper eagerIoFail = throwingMapper.createSpecific(Argument.of(CborIoFailTarget))
        throwingMapper.readValue(holderBytes, CborFallbackWaveHolder)
        JsonMapper deferredLookupFail = CborFallbackWaveState.LOOKUP_FAIL.get()
        JsonMapper deferredCreateFail = CborFallbackWaveState.CREATE_SPECIFIC_FAIL.get()
        JsonMapper deferredIoFail = CborFallbackWaveState.IO_FAIL.get()

        then: 'lookup failures produce identical results on bytes, tree, and read operations'
        deferredLookupFail != null
        deferredLookupFail.writeValueAsBytes(new CborFallbackTarget(name: 'alpha')) ==
            eagerLookupFail.writeValueAsBytes(new CborFallbackTarget(name: 'alpha'))
        deferredLookupFail.readValue(betaBytes, CborFallbackTarget).name ==
            eagerLookupFail.readValue(betaBytes, CborFallbackTarget).name
        deferredLookupFail.readValue(betaBytes, CborFallbackTarget).name == 'beta'
        deferredLookupFail.writeValueToTree(new CborFallbackTarget(name: 'tree')) ==
            eagerLookupFail.writeValueToTree(new CborFallbackTarget(name: 'tree'))
        deferredLookupFail.writeValueToTree(new CborFallbackTarget(name: 'tree')).get('name').getStringValue() == 'tree'
        def lookupTree = throwingMapper.writeValueToTree([name: 'fromTree'])
        deferredLookupFail.readValueFromTree(lookupTree, CborFallbackTarget).name ==
            eagerLookupFail.readValueFromTree(lookupTree, CborFallbackTarget).name
        deferredLookupFail.readValueFromTree(lookupTree, CborFallbackTarget).name == 'fromTree'

        when: 'a subsequent call uses an annotated Argument of the same type after an unannotated fallback'
        def annotatedFallbackArg = annotatedCborFallbackArgument()
        byte[] eagerAnnotatedBytes = eagerLookupFail.writeValueAsBytes(annotatedFallbackArg, new CborFallbackTarget(name: 'alpha', secret: 'hidden'))
        byte[] deferredAnnotatedBytes = deferredLookupFail.writeValueAsBytes(annotatedFallbackArg, new CborFallbackTarget(name: 'alpha', secret: 'hidden'))
        def eagerAnnotatedIn = eagerLookupFail.readValue(betaWithSecretBytes, annotatedFallbackArg)
        def deferredAnnotatedIn = deferredLookupFail.readValue(betaWithSecretBytes, annotatedFallbackArg)

        then: 'the fallback is not cached under the unannotated type key and respects caller annotations'
        deferredAnnotatedBytes == eagerAnnotatedBytes
        throwingMapper.readValue(deferredAnnotatedBytes, Map) == [name: 'alpha']
        deferredAnnotatedIn.name == eagerAnnotatedIn.name
        deferredAnnotatedIn.name == 'beta'
        eagerAnnotatedIn.secret == null
        deferredAnnotatedIn.secret == null
        deferredLookupFail.@serdeCache.size() == 0

        when: 'updating an existing instance through eager and deferred mappers on lookup failure'
        def eagerExisting = new CborFallbackTarget(name: 'before')
        def deferredExisting = new CborFallbackTarget(name: 'before')
        ((ObjectMapper) eagerLookupFail).updateValue(eagerExisting, Argument.of(CborFallbackTarget), gammaBytes)
        ((ObjectMapper) deferredLookupFail).updateValue(deferredExisting, Argument.of(CborFallbackTarget), gammaBytes)

        then:
        deferredExisting.name == eagerExisting.name
        deferredExisting.name == 'gamma'

        and: 'createSpecific failures also fall back identically across bytes, tree, and read operations'
        deferredCreateFail != null
        deferredCreateFail.writeValueAsBytes(new CborCreateSpecificFailTarget(name: 'c1')) ==
            eagerCreateFail.writeValueAsBytes(new CborCreateSpecificFailTarget(name: 'c1'))
        deferredCreateFail.readValue(c2Bytes, CborCreateSpecificFailTarget).name ==
            eagerCreateFail.readValue(c2Bytes, CborCreateSpecificFailTarget).name
        deferredCreateFail.readValue(c2Bytes, CborCreateSpecificFailTarget).name == 'c2'
        deferredCreateFail.writeValueToTree(new CborCreateSpecificFailTarget(name: 'ctree')) ==
            eagerCreateFail.writeValueToTree(new CborCreateSpecificFailTarget(name: 'ctree'))
        def createTree = throwingMapper.writeValueToTree([name: 'fromCTree'])
        deferredCreateFail.readValueFromTree(createTree, CborCreateSpecificFailTarget).name ==
            eagerCreateFail.readValueFromTree(createTree, CborCreateSpecificFailTarget).name
        deferredCreateFail.readValueFromTree(createTree, CborCreateSpecificFailTarget).name == 'fromCTree'

        when: 'updating an existing instance on createSpecific failure'
        def eagerCreateExisting = new CborCreateSpecificFailTarget(name: 'before')
        def deferredCreateExisting = new CborCreateSpecificFailTarget(name: 'before')
        ((ObjectMapper) eagerCreateFail).updateValue(eagerCreateExisting, Argument.of(CborCreateSpecificFailTarget), c3Bytes)
        ((ObjectMapper) deferredCreateFail).updateValue(deferredCreateExisting, Argument.of(CborCreateSpecificFailTarget), c3Bytes)

        then:
        deferredCreateExisting.name == eagerCreateExisting.name
        deferredCreateExisting.name == 'c3'

        when: 'eager serialization itself fails after specialization succeeds'
        eagerIoFail.writeValueAsBytes(new CborIoFailTarget(name: 'boom'))

        then: 'eager serialize failure propagates'
        def eagerSerEx = thrown(SerdeException)
        eagerSerEx.message.contains('cbor serialize boom')

        when: 'deferred serialization itself fails after specialization succeeds'
        deferredIoFail.writeValueAsBytes(new CborIoFailTarget(name: 'boom'))

        then: 'deferred serialize failure propagates instead of falling back'
        def serEx = thrown(SerdeException)
        serEx.message.contains('cbor serialize boom')

        when: 'eager deserialization itself fails after specialization succeeds'
        eagerIoFail.readValue(betaBytes, CborIoFailTarget)

        then: 'eager deserialize failure propagates'
        def eagerDeserEx = thrown(SerdeException)
        eagerDeserEx.message.contains('cbor deserialize boom')

        when: 'deferred deserialization itself fails after specialization succeeds'
        deferredIoFail.readValue(betaBytes, CborIoFailTarget)

        then: 'deferred deserialize failure propagates instead of falling back'
        def deserEx = thrown(SerdeException)
        deserEx.message.contains('cbor deserialize boom')

        cleanup:
        CborFallbackWaveState.MAPPER.set(null)
        CborFallbackWaveState.LOOKUP_FAIL.set(null)
        CborFallbackWaveState.CREATE_SPECIFIC_FAIL.set(null)
        CborFallbackWaveState.IO_FAIL.set(null)
        ctx.close()
    }

    static class CborWaveState {
        static final AtomicReference<CborObjectMapper> MAPPER = new AtomicReference<>()
        static final AtomicReference<byte[]> EMPTY_B_BYTES = new AtomicReference<>()
        static final AtomicReference<JsonMapper> SAVED_DESER_MAPPER = new AtomicReference<>()
        static final AtomicReference<JsonMapper> SAVED_SER_MAPPER = new AtomicReference<>()
        static final AtomicBoolean FAIL_DESER_ONCE = new AtomicBoolean()
        static final AtomicBoolean FAIL_SER_ONCE = new AtomicBoolean()
    }

    static class CborWaveTrigger {
        String value
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class CborWaveA {
        CborWaveTrigger trigger
        String tail
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class CborWaveB {
        List<CborWaveA> items
        String secret
    }

    private static Argument<CborWaveB> annotatedCborWaveBArgument() {
        def metadata = new MutableAnnotationMetadata()
        metadata.addAnnotation(SerdeConfig.SerIgnored.name, [value: ['secret'] as String[]])
        return Argument.of(CborWaveB, 'cborWaveB', metadata)
    }

    @Singleton
    @Internal
    @Requires(property = 'spec.name', value = 'cborSpecificMapperWave')
    static class CborWaveTriggerSerde implements Deserializer<CborWaveTrigger>, Serializer<CborWaveTrigger> {
        @Override
        Deserializer<CborWaveTrigger> createSpecific(DecoderContext context, Argument<? super CborWaveTrigger> type) throws SerdeException {
            def mapper = CborWaveState.MAPPER.get()
            if (mapper != null && CborWaveState.SAVED_DESER_MAPPER.get() == null) {
                JsonMapper specific = mapper.createSpecific(annotatedCborWaveBArgument())
                CborWaveState.SAVED_DESER_MAPPER.set(specific)
                specific.readValue(CborWaveState.EMPTY_B_BYTES.get(), CborWaveB)
                if (CborWaveState.FAIL_DESER_ONCE.compareAndSet(true, false)) {
                    throw new SerdeException("Simulated failure after CBOR createSpecific during deser wave")
                }
            }
            return this
        }

        @Override
        Serializer<CborWaveTrigger> createSpecific(EncoderContext context, Argument<? extends CborWaveTrigger> type) throws SerdeException {
            def mapper = CborWaveState.MAPPER.get()
            if (mapper != null && CborWaveState.SAVED_SER_MAPPER.get() == null) {
                JsonMapper specific = mapper.createSpecific(annotatedCborWaveBArgument())
                CborWaveState.SAVED_SER_MAPPER.set(specific)
                specific.writeValueAsBytes(new CborWaveB(items: []))
                if (CborWaveState.FAIL_SER_ONCE.compareAndSet(true, false)) {
                    throw new SerdeException("Simulated failure after CBOR createSpecific during ser wave")
                }
            }
            return this
        }

        @Override
        CborWaveTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super CborWaveTrigger> type) throws IOException {
            return new CborWaveTrigger(value: decoder.decodeString())
        }

        @Override
        void serialize(Encoder encoder, EncoderContext context, Argument<? extends CborWaveTrigger> type, CborWaveTrigger value) throws IOException {
            encoder.encodeString(value.value)
        }
    }

    static class CborOverrideWaveState {
        static final AtomicReference<CborObjectMapper> MAPPER = new AtomicReference<>()
        static final AtomicReference<JsonMapper> SPECIFIC = new AtomicReference<>()
        static final AtomicReference<JsonMapper> SPECIFIC_REGISTRY_ONLY = new AtomicReference<>()
    }

    static class CborOverrideTrigger {
        String value
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class CborOverrideWaveHolder {
        CborOverrideTrigger trigger
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class CborOverrideTarget {
        String name
    }

    static class CborRegistryOnlyTarget {
        String name
    }

    @Singleton
    @Requires(property = 'spec.name', value = 'cborDeferredRegistryOverride')
    static class AmbiguousCborRegistryOnlySerdeA implements Serde<CborRegistryOnlyTarget> {
        @Override
        void serialize(Encoder encoder, EncoderContext context, Argument<? extends CborRegistryOnlyTarget> type, CborRegistryOnlyTarget value) throws IOException {
            throw new AssertionError("Should be overridden by mapper registry")
        }

        @Override
        CborRegistryOnlyTarget deserialize(Decoder decoder, DecoderContext context, Argument<? super CborRegistryOnlyTarget> type) throws IOException {
            throw new AssertionError("Should be overridden by mapper registry")
        }
    }

    @Singleton
    @Requires(property = 'spec.name', value = 'cborDeferredRegistryOverride')
    static class AmbiguousCborRegistryOnlySerdeB implements Serde<CborRegistryOnlyTarget> {
        @Override
        void serialize(Encoder encoder, EncoderContext context, Argument<? extends CborRegistryOnlyTarget> type, CborRegistryOnlyTarget value) throws IOException {
            throw new AssertionError("Should be overridden by mapper registry")
        }

        @Override
        CborRegistryOnlyTarget deserialize(Decoder decoder, DecoderContext context, Argument<? super CborRegistryOnlyTarget> type) throws IOException {
            throw new AssertionError("Should be overridden by mapper registry")
        }
    }

    @Singleton
    @Internal
    @Requires(property = 'spec.name', value = 'cborDeferredRegistryOverride')
    static class CborOverrideTriggerSerde implements Deserializer<CborOverrideTrigger> {
        @Override
        Deserializer<CborOverrideTrigger> createSpecific(DecoderContext context, Argument<? super CborOverrideTrigger> type) {
            def mapper = CborOverrideWaveState.MAPPER.get()
            if (mapper != null && CborOverrideWaveState.SPECIFIC.get() == null) {
                CborOverrideWaveState.SPECIFIC.set(mapper.createSpecific(Argument.of(CborOverrideTarget)))
                CborOverrideWaveState.SPECIFIC_REGISTRY_ONLY.set(mapper.createSpecific(Argument.of(CborRegistryOnlyTarget)))
            }
            return this
        }

        @Override
        CborOverrideTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super CborOverrideTrigger> type) throws IOException {
            return new CborOverrideTrigger(value: decoder.decodeString())
        }
    }

    static class OverridingCborRegistry implements SerdeRegistry {
        @Delegate
        final SerdeRegistry delegate
        final AtomicInteger serializerLookups
        final AtomicInteger deserializerLookups
        final AtomicInteger registryOnlySerializerLookups
        final AtomicInteger registryOnlyDeserializerLookups

        OverridingCborRegistry(SerdeRegistry delegate) {
            this(delegate, new AtomicInteger(), new AtomicInteger(), new AtomicInteger(), new AtomicInteger())
        }

        private OverridingCborRegistry(SerdeRegistry delegate,
                                       AtomicInteger serializerLookups,
                                       AtomicInteger deserializerLookups,
                                       AtomicInteger registryOnlySerializerLookups,
                                       AtomicInteger registryOnlyDeserializerLookups) {
            this.delegate = delegate
            this.serializerLookups = serializerLookups
            this.deserializerLookups = deserializerLookups
            this.registryOnlySerializerLookups = registryOnlySerializerLookups
            this.registryOnlyDeserializerLookups = registryOnlyDeserializerLookups
        }

        @Override
        SerdeRegistry cloneWithConfiguration(SerdeConfiguration configuration,
                                             SerializationConfiguration serializationConfiguration,
                                             DeserializationConfiguration deserializationConfiguration) {
            return new OverridingCborRegistry(
                delegate.cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration),
                serializerLookups,
                deserializerLookups,
                registryOnlySerializerLookups,
                registryOnlyDeserializerLookups
            )
        }

        @Override
        SerdeRegistry cloneWithConfiguration(SerdeConfiguration configuration,
                                             SerializationConfiguration serializationConfiguration,
                                             DeserializationConfiguration deserializationConfiguration,
                                             SerdeIntrospections introspections) {
            return new OverridingCborRegistry(
                delegate.cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration, introspections),
                serializerLookups,
                deserializerLookups,
                registryOnlySerializerLookups,
                registryOnlyDeserializerLookups
            )
        }

        @Override
        <T> Serializer<? super T> findSerializer(Argument<? extends T> forType) throws SerdeException {
            if (forType.type == CborOverrideTarget) {
                serializerLookups.incrementAndGet()
                return new Serializer<Object>() {
                    @Override
                    void serialize(Encoder encoder, Serializer.EncoderContext ctx, Argument<?> type, Object value) throws IOException {
                        encoder.encodeString("overridden:${((CborOverrideTarget) value).name}")
                    }
                }
            }
            if (forType.type == CborRegistryOnlyTarget) {
                registryOnlySerializerLookups.incrementAndGet()
                return new Serializer<Object>() {
                    @Override
                    void serialize(Encoder encoder, Serializer.EncoderContext ctx, Argument<?> type, Object value) throws IOException {
                        encoder.encodeString("registry-only:${((CborRegistryOnlyTarget) value).name}")
                    }
                }
            }
            return delegate.findSerializer(forType)
        }

        @Override
        <T> Deserializer<? extends T> findDeserializer(Argument<? extends T> type) throws SerdeException {
            if (type.type == CborOverrideTarget) {
                deserializerLookups.incrementAndGet()
                return new UpdatingDeserializer<CborOverrideTarget>() {
                    @Override
                    CborOverrideTarget deserialize(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super CborOverrideTarget> arg) throws IOException {
                        return new CborOverrideTarget(name: "overridden-read:${decoder.decodeString()}")
                    }

                    @Override
                    void deserializeInto(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super CborOverrideTarget> arg, CborOverrideTarget value) throws IOException {
                        value.name = "overridden-update:${decoder.decodeString()}"
                    }
                }
            }
            if (type.type == CborRegistryOnlyTarget) {
                registryOnlyDeserializerLookups.incrementAndGet()
                return new UpdatingDeserializer<CborRegistryOnlyTarget>() {
                    @Override
                    CborRegistryOnlyTarget deserialize(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super CborRegistryOnlyTarget> arg) throws IOException {
                        return new CborRegistryOnlyTarget(name: "registry-only-read:${decoder.decodeString()}")
                    }

                    @Override
                    void deserializeInto(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super CborRegistryOnlyTarget> arg, CborRegistryOnlyTarget value) throws IOException {
                        value.name = "registry-only-update:${decoder.decodeString()}"
                    }
                }
            }
            return delegate.findDeserializer(type)
        }
    }

    static class CborFallbackWaveState {
        static final AtomicReference<CborObjectMapper> MAPPER = new AtomicReference<>()
        static final AtomicReference<JsonMapper> LOOKUP_FAIL = new AtomicReference<>()
        static final AtomicReference<JsonMapper> CREATE_SPECIFIC_FAIL = new AtomicReference<>()
        static final AtomicReference<JsonMapper> IO_FAIL = new AtomicReference<>()
    }

    static class CborFallbackTrigger {
        String value
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class CborFallbackWaveHolder {
        CborFallbackTrigger trigger
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class CborFallbackTarget {
        String name
        String secret
    }

    private static Argument<CborFallbackTarget> annotatedCborFallbackArgument() {
        def metadata = new MutableAnnotationMetadata()
        metadata.addAnnotation(SerdeConfig.SerIgnored.name, [value: ['secret'] as String[]])
        return Argument.of(CborFallbackTarget, 'cborFallbackTarget', metadata)
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class CborCreateSpecificFailTarget {
        String name
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class CborIoFailTarget {
        String name
    }

    @Singleton
    @Internal
    @Requires(property = 'spec.name', value = 'cborDeferredRegistryFallback')
    static class CborFallbackTriggerSerde implements Deserializer<CborFallbackTrigger> {
        @Override
        Deserializer<CborFallbackTrigger> createSpecific(DecoderContext context, Argument<? super CborFallbackTrigger> type) {
            def mapper = CborFallbackWaveState.MAPPER.get()
            if (mapper != null && CborFallbackWaveState.LOOKUP_FAIL.get() == null) {
                CborFallbackWaveState.LOOKUP_FAIL.set(mapper.createSpecific(Argument.of(CborFallbackTarget)))
                CborFallbackWaveState.CREATE_SPECIFIC_FAIL.set(mapper.createSpecific(Argument.of(CborCreateSpecificFailTarget)))
                CborFallbackWaveState.IO_FAIL.set(mapper.createSpecific(Argument.of(CborIoFailTarget)))
            }
            return this
        }

        @Override
        CborFallbackTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super CborFallbackTrigger> type) throws IOException {
            return new CborFallbackTrigger(value: decoder.decodeString())
        }
    }

    static class ThrowingCborRegistry implements SerdeRegistry {
        @Delegate
        final SerdeRegistry delegate

        ThrowingCborRegistry(SerdeRegistry delegate) {
            this.delegate = delegate
        }

        @Override
        SerdeRegistry cloneWithConfiguration(SerdeConfiguration configuration,
                                             SerializationConfiguration serializationConfiguration,
                                             DeserializationConfiguration deserializationConfiguration) {
            return new ThrowingCborRegistry(
                delegate.cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration)
            )
        }

        @Override
        SerdeRegistry cloneWithConfiguration(SerdeConfiguration configuration,
                                             SerializationConfiguration serializationConfiguration,
                                             DeserializationConfiguration deserializationConfiguration,
                                             SerdeIntrospections introspections) {
            return new ThrowingCborRegistry(
                delegate.cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration, introspections)
            )
        }

        @Override
        <T> Serializer<? super T> findSerializer(Argument<? extends T> forType) throws SerdeException {
            if (forType.type == CborFallbackTarget) {
                throw new SerdeException("Simulated CBOR registry serializer lookup failure")
            }
            if (forType.type == CborCreateSpecificFailTarget) {
                return new Serializer<CborCreateSpecificFailTarget>() {
                    @Override
                    Serializer<CborCreateSpecificFailTarget> createSpecific(Serializer.EncoderContext ctx, Argument<? extends CborCreateSpecificFailTarget> type) throws SerdeException {
                        throw new SerdeException("Simulated CBOR registry serializer createSpecific failure")
                    }

                    @Override
                    void serialize(Encoder encoder, Serializer.EncoderContext ctx, Argument<? extends CborCreateSpecificFailTarget> type, CborCreateSpecificFailTarget value) throws IOException {
                        throw new AssertionError("Should not reach serialize")
                    }
                }
            }
            if (forType.type == CborIoFailTarget) {
                return new Serializer<CborIoFailTarget>() {
                    @Override
                    void serialize(Encoder encoder, Serializer.EncoderContext ctx, Argument<? extends CborIoFailTarget> type, CborIoFailTarget value) throws IOException {
                        throw new SerdeException("cbor serialize boom")
                    }
                }
            }
            return delegate.findSerializer(forType)
        }

        @Override
        <T> Deserializer<? extends T> findDeserializer(Argument<? extends T> type) throws SerdeException {
            if (type.type == CborFallbackTarget) {
                throw new SerdeException("Simulated CBOR registry deserializer lookup failure")
            }
            if (type.type == CborCreateSpecificFailTarget) {
                return new Deserializer<CborCreateSpecificFailTarget>() {
                    @Override
                    Deserializer<CborCreateSpecificFailTarget> createSpecific(Deserializer.DecoderContext ctx, Argument<? super CborCreateSpecificFailTarget> arg) throws SerdeException {
                        throw new SerdeException("Simulated CBOR registry deserializer createSpecific failure")
                    }

                    @Override
                    CborCreateSpecificFailTarget deserialize(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super CborCreateSpecificFailTarget> arg) throws IOException {
                        throw new AssertionError("Should not reach deserialize")
                    }
                }
            }
            if (type.type == CborIoFailTarget) {
                return new Deserializer<CborIoFailTarget>() {
                    @Override
                    CborIoFailTarget deserialize(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super CborIoFailTarget> arg) throws IOException {
                        throw new SerdeException("cbor deserialize boom")
                    }
                }
            }
            return delegate.findDeserializer(type)
        }
    }
}
