package io.micronaut.serde.support.serializers

import io.micronaut.core.type.Argument
import io.micronaut.serde.Encoder
import io.micronaut.serde.Serializer
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.serde.exceptions.path.CollectionItemReferencePath
import spock.lang.Specification

class StringIterableSerializerSpec extends Specification {

    void "the path of an error has the index of the failed element after null elements in #type.simpleName"() {
        given:
        Encoder array = Mock()
        Encoder encoder = Mock()
        Iterable<String> values = type.getDeclaredConstructor().newInstance()
        values.addAll(["a", null, null, "bad", "b"])

        when:
        StringIterableSerializer.INSTANCE.serialize(encoder, Stub(Serializer.EncoderContext), Argument.listOf(String), values)

        then:
        1 * encoder.encodeArray(_) >> array
        1 * array.encodeString("a")
        2 * array.encodeNull()
        1 * array.encodeString("bad") >> { throw new SerdeException("failed") }
        0 * array.encodeString("b")
        SerdeException e = thrown()
        e.path.size() == 1
        (e.path.first() as CollectionItemReferencePath).index == 3

        where:
        type << [ArrayList, LinkedList]
    }
}
