package io.micronaut.serde.cbor

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.annotation.Internal
import io.micronaut.core.type.Argument
import io.micronaut.inject.annotation.MutableAnnotationMetadata
import io.micronaut.json.JsonMapper
import io.micronaut.serde.Decoder
import io.micronaut.serde.Deserializer
import io.micronaut.serde.Encoder
import io.micronaut.serde.Serializer
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.annotation.SerdeableGenerated
import io.micronaut.serde.cbor.data.Book
import io.micronaut.serde.config.annotation.SerdeConfig
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.inject.Singleton
import spock.lang.Specification

import java.util.concurrent.atomic.AtomicBoolean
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
}
