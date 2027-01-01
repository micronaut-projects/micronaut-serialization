package io.micronaut.serde.jackson

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.core.io.buffer.ReadBuffer
import io.micronaut.core.io.buffer.ReadBufferFactory
import io.micronaut.json.JsonSyntaxException
import java.nio.ByteBuffer
import io.micronaut.serde.Decoder
import io.micronaut.serde.Deserializer
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.inject.Singleton
import spock.lang.Specification
import tools.jackson.core.StreamReadFeature

@MicronautTest
class SpecificJsonMapperSpec extends Specification {

    @Inject ObjectMapper objectMapper
    @Inject JacksonJsonMapper jacksonJsonMapper

    void 'read buffers parse their heap slice without allocating an array'() {
        given:
        byte[] bytes = 'junk{"name":"Fred"}tail'.bytes
        def buffer = Mock(ReadBuffer)

        when:
        def value = jacksonJsonMapper.readValue(buffer, Argument.of(TestX))

        then:
        1 * buffer.useFastHeapBuffer(_) >> { arguments ->
            arguments[0].apply(ByteBuffer.wrap(bytes, 4, bytes.length - 8))
        }
        0 * buffer.toArray()
        value.name == 'Fred'
    }

    void 'read buffers support JSON null and direct input'() {
        given:
        def input = ByteBuffer.allocateDirect(4)
        input.put('null'.bytes).flip()
        def buffer = ReadBufferFactory.getJdkFactory().adapt(input)

        expect:
        jacksonJsonMapper.readValue(buffer, Argument.of(TestX)) == null
        jacksonJsonMapper.readValue(ReadBufferFactory.getJdkFactory().adapt('null'.bytes), Argument.of(TestX)) == null
    }

    void 'malformed read buffers preserve syntax exceptions'() {
        when:
        jacksonJsonMapper.readValue(ReadBufferFactory.getJdkFactory().adapt('{'.bytes), Argument.of(TestX))

        then:
        thrown(JsonSyntaxException)
    }

    void 'read buffers respect the array offset and limit of a slice'() {
        given:
        def slice = ByteBuffer.wrap('99123'.bytes, 1, 3).slice()
        slice.position(1)

        expect:
        slice.arrayOffset() == 1
        jacksonJsonMapper.readValue(ReadBufferFactory.getJdkFactory().adapt(slice), Argument.of(Integer)) == 12
    }

    void 'read buffers keep the exceptions of a deserializer'() {
        given:
        def context = ApplicationContext.run()
        def mapper = context.getBean(JacksonJsonMapper)

        when:
        mapper.readValue(ReadBufferFactory.getJdkFactory().adapt('"checked"'.bytes), Argument.of(FailingValue))

        then:
        def checked = thrown(IOException)
        checked.message == 'checked'

        when:
        mapper.readValue(ReadBufferFactory.getJdkFactory().adapt('"unchecked"'.bytes), Argument.of(FailingValue))

        then:
        def unchecked = thrown(UncheckedIOException)
        unchecked.cause.message == 'unchecked'

        cleanup:
        context.close()
    }

    void 'the location of a syntax error does not show memory that a read buffer released'() {
        given:
        def configuration = new SerdeJacksonConfiguration()
        configuration.streamReadFeatures = [(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION): true]
        def mapper = jacksonJsonMapper.cloneWithConfiguration(configuration)
        byte[] memory = '{"name":first}'.bytes
        def buffer = Stub(ReadBuffer) {
            toArray() >> memory.clone()
            useFastHeapBuffer(_) >> { arguments ->
                try {
                    return arguments[0].apply(ByteBuffer.wrap(memory))
                } finally {
                    // a pooled buffer is released here, and its memory used for other data
                    System.arraycopy('{"name":other}'.bytes, 0, memory, 0, memory.length)
                }
            }
        }

        when:
        mapper.readValue(buffer, Argument.of(TestX))

        then:
        def e = thrown(JsonSyntaxException)
        e.message.contains('{"name":first}')
        !e.message.contains('other')
    }

    void "test specific mapper"() {
        when:
            def specific = objectMapper.createSpecific(Argument.of(TestX))
        then:
            specific.writeValueAsString(new TestX(name: "Fred")) == '{"name":"Fred"}'
            specific.@specificType
            specific.@specificSerializer
            specific.@specificDeserializer

    }

    void "the serdes of types without annotations are created once"() {
        given:
            def mapper = jacksonJsonMapper.cloneWithConfiguration(null, null, null)
            def annotated = Argument.of(TestX, 'x', new io.micronaut.inject.annotation.MutableAnnotationMetadata().tap {
                addAnnotation('com.fasterxml.jackson.annotation.JsonView', [value: Object])
            })

        when:
            def first = mapper.writeValueAsString(new TestX(name: "Fred"))
            def second = mapper.writeValueAsString(Argument.of(TestX), new TestX(name: "Bob"))
            def read = mapper.readValue('{"name":"Fred"}', TestX)
            def readAgain = mapper.readValue('{"name":"Bob"}', Argument.of(TestX))
            mapper.readValue('{"name":"Ann"}', annotated)
            mapper.writeValueAsString(annotated, new TestX(name: "Ann"))

        then:
            first == '{"name":"Fred"}'
            second == '{"name":"Bob"}'
            read.name == 'Fred'
            readAgain.name == 'Bob'
            mapper.@serdeCache.@serializers.size() == 1
            mapper.@serdeCache.@deserializers.size() == 1
    }

    void "the serdes are cached by type, whatever the names of the arguments"() {
        given:
            def mapper = jacksonJsonMapper.cloneWithConfiguration(null, null, null)

        when:
            mapper.writeValueAsString(Argument.of(TestX, 'first'), new TestX(name: "Fred"))
            mapper.writeValueAsString(Argument.of(TestX, 'second'), new TestX(name: "Bob"))
            def strings = mapper.writeValueAsString(Argument.listOf(String), ['a'])
            def numbers = mapper.writeValueAsString(Argument.listOf(Integer), [1])
            def readStrings = mapper.readValue('["1"]', Argument.listOf(String))
            def readNumbers = mapper.readValue('["1"]', Argument.listOf(Integer))

        then:
            strings == '["a"]'
            numbers == '[1]'
            readStrings == ['1']
            readNumbers == [1]
            mapper.@serdeCache.@serializers.size() == 3
            mapper.@serdeCache.@deserializers.size() == 2
    }

    void "untyped maps reuse the serializers of their values"() {
        given:
            def mapper = jacksonJsonMapper.cloneWithConfiguration(null, null, null)
            def type = Argument.mapOf(String, Object)
            Map<String, Object> value = [id: 1, owner: [name: 'Fred'], items: [[sku: 'a'], 'b']]
            def valueSerializer = { ->
                def field = Class.forName('io.micronaut.serde.support.serializers.AbstractMapObjectSerializer').getDeclaredField('valueSerializer')
                field.accessible = true
                field.get(mapper.@serdeCache.@serializers.values().first())
            }
            def inners = { serializer ->
                def field = serializer.class.getDeclaredField('inners')
                field.accessible = true
                new HashMap(field.get(serializer)).collectEntries { k, v -> [k, v.serializer()] }
            }

        when:
            def first = mapper.writeValueAsString(type, value)
            def firstInners = inners(valueSerializer())
            def second = mapper.writeValueAsString(type, value)
            def secondInners = inners(valueSerializer())

        then:
            first == '{"id":1,"owner":{"name":"Fred"},"items":[{"sku":"a"},"b"]}'
            second == first
            firstInners.keySet() == [Integer, LinkedHashMap, ArrayList] as Set
            firstInners.every { k, v -> secondInners[k].is(v) }
    }

    void "untyped maps keep the serializers bound to a document only for that document"() {
        given:
            def mapper = jacksonJsonMapper.cloneWithConfiguration(null, null, null)
            def type = Argument.mapOf(String, Object)
            def valueSerializer = { ->
                def field = Class.forName('io.micronaut.serde.support.serializers.AbstractMapObjectSerializer').getDeclaredField('valueSerializer')
                field.accessible = true
                field.get(mapper.@serdeCache.@serializers.get(type))
            }
            def inners = { serializer ->
                def field = serializer.class.getDeclaredField('inners')
                field.accessible = true
                new HashMap(field.get(serializer))
            }
            example.retain.RetainingSerializer.SPECIFICS.set(0)

        when:
            def first = mapper.writeValueAsString(type, [a: new example.retain.Retained(name: 'x'), b: new example.retain.Retained(name: 'y'), n: 1])
            def second = mapper.writeValueAsString(type, [a: new example.retain.Retained(name: 'z'), n: 2])

        then:
            first == '{"a":"x","b":"y","n":1}'
            second == '{"a":"z","n":2}'
            // created once for each document, and kept by the document rather than by the serializer that the mapper caches
            example.retain.RetainingSerializer.SPECIFICS.get() == 2
            inners(valueSerializer()).keySet() == [Integer, example.retain.Retained] as Set
            !(inners(valueSerializer())[example.retain.Retained].serializer() instanceof example.retain.RetainingSerializer.Specific)
    }

    void "a property with feature overrides reuses the serializers bound to its document"() {
        given:
            def mapper = jacksonJsonMapper.cloneWithConfiguration(null, null, null)
            example.retain.RetainingSerializer.SPECIFICS.set(0)
            def holder = new FeatureMapHolder(values: [b: new example.retain.Retained(name: 'y'), a: new example.retain.Retained(name: 'x'), c: new example.retain.Retained(name: 'z')])

        when:
            def first = mapper.writeValueAsString(holder)
            def second = mapper.writeValueAsString(holder)

        then:
            first == '{"values":{"a":"x","b":"y","c":"z"}}'
            second == first
            // created once for each document, not once for each value
            example.retain.RetainingSerializer.SPECIFICS.get() == 2
    }

    void "lists of placeholder and plain elements are cached apart when the #first list goes first"() {
        given:
            def mapper = jacksonJsonMapper.cloneWithConfiguration(null, null, null)
            // the elements of the first are type variables, written by their runtime type; those of the second are not
            def types = [placeholder: Argument.of(List, Animal), plain: Argument.listOf(Animal)]
            def expected = [placeholder: '[{"name":"Rex","barks":true}]', plain: '[{"name":"Rex"}]']
            List<Animal> dogs = [new Dog(name: 'Rex', barks: true)]
            def order = first == 'placeholder' ? ['placeholder', 'plain'] : ['plain', 'placeholder']

        expect:
            order.collect { mapper.writeValueAsString(types[it], dogs) } == order.collect { expected[it] }
            order.collect { mapper.writeValueAsString(types[it], dogs) } == order.collect { expected[it] }
            mapper.@serdeCache.@serializers.size() == 2

        where:
            first << ['placeholder', 'plain']
    }

    void "derived mappers share the JSON factory and its buffer pool"() {
        when:
            def factory = jacksonJsonMapper.@jsonFactory
            def specific = jacksonJsonMapper.createSpecific(Argument.of(TestX))
            def withView = jacksonJsonMapper.cloneWithViewClass(Object)
            def withSerdeConfiguration = jacksonJsonMapper.cloneWithConfiguration(null, null, null)
            def withJacksonConfiguration = jacksonJsonMapper.cloneWithConfiguration(jacksonJsonMapper.@jacksonConfiguration)

        then:
            specific.@jsonFactory.is(factory)
            withView.@jsonFactory.is(factory)
            withSerdeConfiguration.@jsonFactory.is(factory)
            !withJacksonConfiguration.@jsonFactory.is(factory)
            specific.writeValueAsString(new TestX(name: "Fred")) == '{"name":"Fred"}'
    }

    void "write value as bytes uses the thread local buffer recycler on platform threads"() {
        given:
            def recyclerPool = jacksonJsonMapper.@jsonFactory._getRecyclerPool()

        when:
            def bytes = jacksonJsonMapper.writeValueAsBytes(new TestX(name: "Fred"))

        then:
            new String(bytes) == '{"name":"Fred"}'
            recyclerPool instanceof VirtualThreadAwareRecyclerPool
            recyclerPool.pooledCount() == 0
    }

    void "write typed value as bytes uses the thread local buffer recycler on platform threads"() {
        given:
            def recyclerPool = jacksonJsonMapper.@jsonFactory._getRecyclerPool()

        when:
            def bytes = jacksonJsonMapper.writeValueAsBytes(Argument.of(TestX), new TestX(name: "Fred"))

        then:
            new String(bytes) == '{"name":"Fred"}'
            recyclerPool instanceof VirtualThreadAwareRecyclerPool
            recyclerPool.pooledCount() == 0
    }

    void "read value from bytes uses the thread local buffer recycler on platform threads"() {
        given:
            def recyclerPool = jacksonJsonMapper.@jsonFactory._getRecyclerPool()

        when:
            def value = jacksonJsonMapper.readValue('{"name":"Fred"}'.bytes, Argument.of(TestX))

        then:
            value.name == "Fred"
            recyclerPool instanceof VirtualThreadAwareRecyclerPool
            recyclerPool.pooledCount() == 0
    }

    void "read value from stream uses the thread local buffer recycler on platform threads"() {
        given:
            def recyclerPool = jacksonJsonMapper.@jsonFactory._getRecyclerPool()

        when:
            def value = jacksonJsonMapper.readValue(new ByteArrayInputStream('{"name":"Fred"}'.bytes), Argument.of(TestX))

        then:
            value.name == "Fred"
            recyclerPool instanceof VirtualThreadAwareRecyclerPool
            recyclerPool.pooledCount() == 0
    }

    @Serdeable
    static class FeatureMapHolder {
        @com.fasterxml.jackson.annotation.JsonFormat(with = com.fasterxml.jackson.annotation.JsonFormat.Feature.WRITE_SORTED_MAP_ENTRIES)
        Map<String, Object> values
    }

    @Serdeable
    static class Animal {
        String name
    }

    @Serdeable
    static class Dog extends Animal {
        boolean barks
    }

    @Serdeable
    static class TestX {
        String name
    }

}

class FailingValue {
}

@Singleton
class FailingValueDeserializer implements Deserializer<FailingValue> {

    @Override
    FailingValue deserialize(Decoder decoder, Deserializer.DecoderContext context, Argument<? super FailingValue> type) throws IOException {
        def message = decoder.decodeString()
        if (message == 'checked') {
            throw new IOException(message)
        }
        throw new UncheckedIOException(new IOException(message))
    }
}
