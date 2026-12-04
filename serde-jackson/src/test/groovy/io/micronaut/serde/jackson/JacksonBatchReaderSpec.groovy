package io.micronaut.serde.jackson

import io.micronaut.core.type.Argument
import io.micronaut.json.JsonSyntaxException
import io.micronaut.json.JsonValueBatchReader
import io.micronaut.serde.Decoder
import io.micronaut.serde.Deserializer
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.inject.Singleton
import spock.lang.Specification
import tools.jackson.core.json.JsonReadFeature

import java.nio.charset.StandardCharsets

@MicronautTest
class JacksonBatchReaderSpec extends Specification {

    @Inject JacksonJsonMapper mapper

    void "the mapper reads batches with its default settings"() {
        expect:
            mapper.supportsBatchReading()
            mapper.createSpecific(Argument.of(Item)).supportsBatchReading()
    }

    void "the elements of an array enclosed by its brackets are read one at a time"() {
        given:
            byte[] bytes = utf8('[{"name":"a"}, {"name":"b"} ,{"name":"c"}]')

        when:
            def names = readAll(mapper.createBatchReader(bytes, 1, bytes.length - 2, true, true, Argument.of(Item)))

        then:
            names == ['a', 'b', 'c']
    }

    void "the elements of an array that are not enclosed are read without the bytes around them"() {
        given:
            String elements = '{"name":"a"},{"name":"b"}'
            // the bytes around the batch are not JSON: they may belong to other buffers
            byte[] bytes = utf8('x{' + elements + '}x')

        when:
            def names = readAll(mapper.createBatchReader(bytes, 2, utf8(elements).length, true, false, Argument.of(Item)))

        then:
            names == ['a', 'b']
    }

    void "the values of a JSON stream are read one at a time"() {
        given:
            String values = '{"name":"a"}\n{"name":"b"}\n  {"name":"c"}'
            byte[] bytes = utf8('xx' + values + 'xx')

        when:
            def names = readAll(mapper.createBatchReader(bytes, 2, utf8(values).length, false, false, Argument.of(Item)))

        then:
            names == ['a', 'b', 'c']
    }

    void "a specific mapper reads batches of its type"() {
        given:
            def type = Argument.of(Item)
            def specific = mapper.createSpecific(type)
            byte[] bytes = utf8('[{"name":"a"},{"name":"b"}]')

        when:
            def names = readAll(specific.createBatchReader(bytes, 1, bytes.length - 2, true, true, type))

        then:
            names == ['a', 'b']
    }

    void "values that are collections are read whole"() {
        given:
            byte[] bytes = utf8('[[1,2],[3,4]]')

        when:
            def reader = mapper.createBatchReader(bytes, 1, bytes.length - 2, true, true, Argument.listOf(Integer))
            def values = []
            while (reader.hasNext()) {
                values << reader.next()
            }
            reader.close()

        then:
            values == [[1, 2], [3, 4]]
    }

    void "a JSON null is read as null and is not the end of the batch"() {
        given:
            byte[] bytes = utf8('[{"name":"a"},null,{"name":"b"}]')
            def reader = mapper.createBatchReader(bytes, 1, bytes.length - 2, true, true, Argument.of(Item))

        expect:
            reader.hasNext()
            reader.next().name == 'a'
            reader.hasNext()
            reader.next() == null
            reader.hasNext()
            reader.next().name == 'b'
            !reader.hasNext()
            reader.next() == null

        cleanup:
            reader.close()
    }

    void "a skipped value is not bound"() {
        given:
            byte[] bytes = utf8('[{"name":"a"},{"name":"b"}]')
            def reader = mapper.createBatchReader(bytes, 1, bytes.length - 2, true, true, Argument.of(Item))

        when:
            reader.skip()

        then:
            reader.hasNext()
            reader.next().name == 'b'
            !reader.hasNext()

        cleanup:
            reader.close()
    }

    void "skipping a malformed value fails"() {
        given:
            byte[] bytes = utf8('"a\\q" ')
            def reader = mapper.createBatchReader(bytes, 0, bytes.length, false, false, Argument.of(String))

        when:
            reader.skip()

        then:
            thrown(JsonSyntaxException)

        cleanup:
            reader.close()
    }

    void "a value that does not decode fails as it does alone"() {
        given:
            byte[] bytes = utf8('[{"name":"a"},[1]]')
            def reader = mapper.createBatchReader(bytes, 1, bytes.length - 2, true, true, Argument.of(Item))

        when:
            def first = reader.next()
            mapper.readValue(utf8('[1]'), Argument.of(Item))

        then:
            first.name == 'a'
            def alone = thrown(SerdeException)

        when:
            reader.next()

        then:
            def batched = thrown(SerdeException)
            batched.class == alone.class

        cleanup:
            reader.close()
    }

    void "malformed JSON in a batch is a syntax error"() {
        given:
            byte[] bytes = utf8('[{"name":"a"},{"name":}]')
            def reader = mapper.createBatchReader(bytes, 1, bytes.length - 2, true, true, Argument.of(Item))

        when:
            reader.next()
            reader.next()

        then:
            thrown(JsonSyntaxException)

        cleanup:
            reader.close()
    }

    void "a keyword in a JSON stream must be followed by whitespace"() {
        given:
            byte[] bytes = utf8('true"false"')
            def reader = mapper.createBatchReader(bytes, 0, bytes.length, false, false, Argument.of(Object))

        when:
            def first = reader.next()
            reader.hasNext()

        then:
            first == true
            thrown(JsonSyntaxException)

        cleanup:
            reader.close()
    }

    void "each value is read with a decoder of its own, so that a value a deserializer leaves unread does not move the next one"() {
        given:
            byte[] bytes = utf8('[{"first":"a","second":"x"},{"first":"b","second":"y"}]')
            def reader = mapper.createBatchReader(bytes, 1, bytes.length - 2, true, true, Argument.of(Partial))

        expect:
            mapper.readValue(utf8('{"first":"a","second":"x"}'), Argument.of(Partial)).first == 'a'
            reader.next().first == 'a'
            reader.hasNext()
            reader.next().first == 'b'
            !reader.hasNext()

        cleanup:
            reader.close()
    }

    void "a mapper with a read feature that extends the JSON syntax does not read batches"() {
        given:
            def configuration = new SerdeJacksonConfiguration()
            configuration.jsonReadFeatures = [(JsonReadFeature.ALLOW_SINGLE_QUOTES): true]
            def lenient = mapper.cloneWithConfiguration(configuration)

        when:
            lenient.createBatchReader(utf8('[1,2]'), 1, 3, true, true, Argument.of(Integer))

        then:
            !lenient.supportsBatchReading()
            thrown(UnsupportedOperationException)
    }

    private static List<String> readAll(JsonValueBatchReader<Item> reader) {
        List<String> names = []
        try {
            while (reader.hasNext()) {
                names << reader.next().name
            }
        } finally {
            reader.close()
        }
        names
    }

    private static byte[] utf8(String s) {
        s.getBytes(StandardCharsets.UTF_8)
    }

    @Serdeable
    static class Item {
        String name
    }

    static class Partial {
        String first
    }

    /**
     * Reads the first property of an object and leaves the rest unread.
     */
    @Singleton
    static class PartialDeserializer implements Deserializer<Partial> {
        @Override
        Partial deserialize(Decoder decoder, Deserializer.DecoderContext context, Argument<? super Partial> type) throws IOException {
            Decoder object = decoder.decodeObject(type)
            object.decodeKey()
            new Partial(first: object.decodeString())
        }
    }
}
