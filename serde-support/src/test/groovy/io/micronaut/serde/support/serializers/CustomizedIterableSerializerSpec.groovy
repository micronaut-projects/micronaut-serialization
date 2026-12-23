package io.micronaut.serde.support.serializers

import io.micronaut.core.type.Argument
import io.micronaut.serde.Encoder
import io.micronaut.serde.Serializer
import io.micronaut.serde.util.GeneratedElementsSerializer
import spock.lang.Specification

class CustomizedIterableSerializerSpec extends Specification {

    private final Argument<Integer> elementType = Argument.of(Integer)
    private final Argument<List<Integer>> type = Argument.listOf(Integer)
    private final Encoder array = Mock()
    private final Encoder encoder = Mock()
    private final Serializer.EncoderContext context = Stub()

    void "a serializer that writes the elements of a list is called once for the elements of a #values.class.simpleName"() {
        given:
        def recording = new RecordingSerializer()

        when:
        new CustomizedIterableSerializer<Integer>(elementType, recording).serialize(encoder, context, type, values)

        then:
        1 * encoder.encodeArray(type) >> array
        1 * array.close()
        0 * _
        recording.lists == [[array, type, elementType, values, [1, null, 2]]]
        recording.elements.empty

        where:
        values << [new ArrayList<>([1, null, 2]), new LinkedList<>([1, null, 2])]
    }

    void "a serializer that does not write lists is called for each element of a #values.class.simpleName"() {
        given:
        Serializer<Integer> serializer = Mock()

        when:
        new CustomizedIterableSerializer<Integer>(elementType, serializer).serialize(encoder, context, type, values)

        then:
        1 * encoder.encodeArray(type) >> array
        1 * serializer.serialize(array, context, elementType, 1)
        1 * array.encodeNull()
        1 * serializer.serialize(array, context, elementType, 2)

        where:
        values << [new ArrayList<>([1, null, 2]), new LinkedList<>([1, null, 2])]
    }

    private static class RecordingSerializer implements Serializer<Integer>, GeneratedElementsSerializer<Integer> {
        final List<List<Object>> lists = []
        final List<Integer> elements = []

        @Override
        void serialize(Encoder encoder, Serializer.EncoderContext context, Argument<? extends Integer> type, Integer value) {
            elements.add(value)
        }

        @Override
        void serializeElements(Encoder encoder, Serializer.EncoderContext context, Argument<? extends Iterable<? extends Integer>> type,
                               Argument<? extends Integer> elementType, Iterable<? extends Integer> values, Iterator<? extends Integer> elements) {
            lists.add([encoder, type, elementType, values, elements.toList()])
        }
    }
}
