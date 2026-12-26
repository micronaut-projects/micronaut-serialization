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
package io.micronaut.serde.jackson.compiletime

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.serde.Encoder
import io.micronaut.serde.KeysAwareEncoder
import io.micronaut.serde.LimitingStream
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.Serializer
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.serde.jackson.JacksonEncoder
import io.micronaut.serde.jackson.JsonCompileSpec
import io.micronaut.serde.jackson.compiletime.SourceGenListShape.Measure
import io.micronaut.serde.jackson.compiletime.SourceGenListShape.Small
import io.micronaut.serde.jackson.compiletime.SourceGenListShape.Wide
import io.micronaut.serde.jackson.compiletime.SourceGenListShape.WideBean
import io.micronaut.serde.util.GeneratedElementsSerializer
import io.micronaut.serde.util.GeneratedSerde
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification
import tools.jackson.core.io.SerializedString
import tools.jackson.core.json.JsonFactory
import tools.jackson.core.json.JsonWriteFeature

/**
 * A generated serializer also writes the elements of a list, in a loop of its own. It has to write, and to fail, as the
 * runtime serializers do.
 */
class GeneratedListParitySpec extends Specification {

    private static final List<String> INCLUSIONS = ['ALWAYS', 'NON_NULL', 'NON_ABSENT', 'NON_EMPTY', 'NON_DEFAULT', 'NEVER']
    private static final Closure<Encoder> MAPPER = { JacksonEncoder.createWithDefaultQuote(it, LimitingStream.DEFAULT_LIMITS) }
    private static final Closure<Encoder> ANY_GENERATOR = { JacksonEncoder.create(it) }

    @Shared
    @AutoCleanup
    ApplicationContext generated = ApplicationContext.run()

    @Shared
    @AutoCleanup
    ApplicationContext runtime = ApplicationContext.run('micronaut.serde.serialization.disable-generated-serializer': true)

    void 'the serializer of a #type.simpleName writes the elements of a list only where it is generated'() {
        expect:
        serializer(generated, Argument.of(type)) instanceof GeneratedElementsSerializer
        !(serializer(runtime, Argument.of(type)) instanceof GeneratedElementsSerializer)

        where:
        type << [Small, Wide, WideBean, SourceGenListShape]
    }

    void 'the elements of a list of #type.simpleName are written by methods of the properties #methods'() {
        given:
        def serializer = serializer(generated, Argument.of(type))
        String source = JsonCompileSpec.generatedTestSource(serializer.class.name)

        expect:
        serializer instanceof GeneratedElementsSerializer
        methodsOfElements(source) == methods

        where:
        type                           | methods
        SourceGenListLayouts.Three     | [[0, 1, 2]]
        SourceGenListLayouts.Four      | [[0, 1, 2], [3]]
        SourceGenListLayouts.Seven     | [[0, 1, 2], [3, 4, 5], [6]]
        SourceGenListLayouts.SevenBean | [[0, 1, 2], [3, 4, 5], [6]]
    }

    void 'a list of #type.simpleName is written with a call of its serializer for each element'() {
        given:
        def serializer = serializer(generated, Argument.of(type))

        expect:
        serializer instanceof GeneratedSerde
        !(serializer instanceof GeneratedElementsSerializer)
        !JsonCompileSpec.generatedTestSource(serializer.class.name).contains('serializeElement')
        json(generated, Argument.listOf(type), values) == json(runtime, Argument.listOf(type), values)

        where:
        type                           | values
        SourceGenListLayouts.Two       | [new SourceGenListLayouts.Two(1, 'a'), null]
        SourceGenListLayouts.Eight     | [new SourceGenListLayouts.Eight(1, 'a', ['b'], 2, null, 3, 'c', new SourceGenListLayouts.Three(4, 'd', null)), null]
        SourceGenListLayouts.EightBean | [new SourceGenListLayouts.EightBean(a: 1, b: 'a', c: ['b'], h: new SourceGenListLayouts.Three(4, 'd', null)), null]
    }

    void 'lists are written as the runtime serializers write them with the inclusion #inclusion'() {
        given:
        def generatedContext = ApplicationContext.run('micronaut.serde.serialization.inclusion': inclusion)
        def runtimeContext = ApplicationContext.run('micronaut.serde.serialization.inclusion': inclusion,
            'micronaut.serde.serialization.disable-generated-serializer': true)

        expect:
        shapes().each { shape ->
            assert json(generatedContext, Argument.of(SourceGenListShape), shape) == json(runtimeContext, Argument.of(SourceGenListShape), shape)
        }

        cleanup:
        generatedContext.close()
        runtimeContext.close()

        where:
        inclusion << INCLUSIONS
    }

    void 'whole floats of a list are written as the runtime serializers write them with the feature #features'() {
        given:
        def generatedContext = ApplicationContext.run(features)
        def runtimeContext = ApplicationContext.run(features + ['micronaut.serde.serialization.disable-generated-serializer': true])
        Argument type = Argument.listOf(Measure)
        def values = [new Measure(900d, 1.5d, 2f, 'a'), null, new Measure(-0d, 7d, 2.5f, null)]

        expect:
        serializer(generatedContext, Argument.of(Measure)) instanceof GeneratedElementsSerializer
        json(generatedContext, type, values) == json(runtimeContext, type, values)
        json(generatedContext, type, values).startsWith(expected)

        cleanup:
        generatedContext.close()
        runtimeContext.close()

        where:
        features                                                               | expected
        [:]                                                                    | '[{"value":900.0,"boxed":1.5,"single":2.0,'
        ['micronaut.serde.serialization.write-whole-floats-as-integers': true] | '[{"value":900,"boxed":1.5,"single":2,'
    }

    void 'the elements of a #collection.class.simpleName are written as the runtime serializers write them'() {
        given:
        Argument type = Argument.of(Iterable, Small)

        expect:
        json(generated, type, collection) == json(runtime, type, collection)

        where:
        collection << [
            [], List.of(), List.of(small(1)), List.of(small(1), small(2), small(3)), new ArrayList<>([small(1), null, small(2)]),
            new LinkedList<>([null, small(1)]), new ArrayDeque<>([small(1), small(2)]), new LinkedHashSet<>([small(1), null]),
            { [small(1), small(2)].iterator() } as Iterable
        ]
    }

    void 'an element of a type that extends that of the list is written as the type of the list says'() {
        given:
        Argument type = Argument.listOf(WideBean)
        def values = [new ExtendedBean(id: 1, name: 'a', added: 'b')]

        expect:
        json(generated, type, values) == json(runtime, type, values)
    }

    void 'the failure of #place has the path that the runtime serializers give it'() {
        when:
        Throwable expected = failure(runtime, type, value)
        Throwable actual = failure(generated, type, value)

        then:
        expected instanceof SerdeException
        actual.class == expected.class
        actual.message == expected.message
        actual.path.toString() == expected.path.toString()
        actual.path.toString().contains(path)

        where:
        place                             | type                            | path   | value
        'an element after a null'         | Argument.listOf(Small)          | '[2]'  | [small(1), null, small(2, 'fail')]
        'an element of a set'             | Argument.of(Set, Small)         | '[1]'  | new LinkedHashSet<>([small(1), small(2, 'fail')])
        'a property of the last method'   | Argument.listOf(Wide)           | '[1]'  | [wide(1), wide(2, 'fail')]
        'a property of a bean'            | Argument.listOf(WideBean)       | '[1]'  | [bean(1), bean(2, 'fail')]
        'an element of a list in a list'  | Argument.listOf(Wide)           | '[1]'  | [new Wide(1, 'a', null, 1, null, [null, small(3, 'fail')], null)]
        'an object of an element'         | Argument.listOf(Wide)           | '[1]'  | [wide(1), new Wide(1, 'a', null, 1, small(3, 'fail'), null, null)]
        'a list of an object'             | Argument.of(SourceGenListShape) | '[0]'  | new SourceGenListShape([small(1, 'fail')], null, null)
    }

    void 'a #type.simpleName that grows while its elements are written is handled as the runtime serializers do'() {
        given:
        Closure<List<WideBean>> growing = {
            List<WideBean> values = type.getDeclaredConstructor().newInstance()
            values.addAll([new GrowingBean(id: 1, list: values), bean(2)])
            return values
        }
        Argument argument = Argument.listOf(WideBean)

        expect:
        outcome(generated, argument, growing()) == outcome(runtime, argument, growing())
        outcome(generated, argument, growing()).contains(expected)

        where:
        type       | expected
        ArrayList  | '"id":2'
        LinkedList | 'ConcurrentModificationException'
    }

    void 'a list that cannot be iterated fails as it does with the runtime serializers'() {
        given:
        Argument type = Argument.of(Iterable, Small)
        Iterable<Small> values = {
            [hasNext: { true }, next: { throw new IllegalArgumentException('no more') }] as Iterator
        } as Iterable

        when:
        Throwable expected = failure(runtime, type, values)
        Throwable actual = failure(generated, type, values)

        then:
        actual.class == expected.class
        actual.message == expected.message
    }

    void 'a list that has no iterator fails as it does with the runtime serializers'() {
        given:
        Argument type = Argument.of(Iterable, Small)

        when:
        Throwable expected = failure(runtime, type, new UnreadableElements())
        Throwable actual = failure(generated, type, new UnreadableElements())

        then:
        actual.class == expected.class
        actual.message == expected.message
        actual.path.toString() == expected.path.toString()
        actual.path.toString().contains('[0]')
    }

    void 'keys are written as the runtime serializers write them with #setting'() {
        given:
        Argument type = Argument.listOf(Wide)
        def values = [new Wide(1, 'ö', "it's", 1, null, null, null)]

        expect:
        requiresKeys(factory, encoder) == required
        encoded(generated, factory, type, values, encoder) == encoded(runtime, factory, type, values, encoder)
        encoded(generated, factory, type, values, encoder).contains(expected)

        where:
        setting                               | encoder       | required | expected                | factory
        'the settings of a mapper'            | MAPPER        | false    | '"naïve":"ö"'           | new JsonFactory()
        'a mapper that writes ASCII'          | MAPPER        | true     | '"naïve":"\\u00F6"'     | JsonFactory.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build()
        'a generator of the default settings' | ANY_GENERATOR | true     | '"naïve":"ö"'           | new JsonFactory()
        'an apostrophe as the quote'          | ANY_GENERATOR | true     | "'owner'sName':'it\\'s'" | JsonFactory.builder().quoteChar("'" as char).build()
        'an underscore as the quote'          | ANY_GENERATOR | true     | '_item_count_:1'        | JsonFactory.builder().quoteChar('_' as char).build()
    }

    void 'the encoder of a mapper writes a name as its prepared form whatever its characters are'() {
        given:
        def names = (0..0xFFFF).findAll { !Character.isSurrogate(it as char) }.collate(256)
            .collect { points -> points.collect { new String(Character.toChars(it)) }.join('') } + ['\uD83D\uDE00', 'a' * 20_000, 'ö' * 20_000]

        expect:
        names.each { name ->
            assert written { it.writeName(new SerializedString(name)) } == written { MAPPER(it).encodeKey(name) }
        }
    }

    /**
     * @return The indexes of the properties that each method writes for an element, in the order of the calls
     */
    private static List<List<Integer>> methodsOfElements(String source) {
        String elements = source.substring(source.indexOf('public void serializeElements('))
        List<String> methods = elements.split(/private void (?=serializeElementProperties)/) as List
        List<String> calls = methods[0].findAll(/this\.(serializeElementProperties\d+)\(/) { it[1] }
        assert methods[0].contains('KeysAwareEncoder keysAwareEncoder = KeysAwareEncoder.whereRequired(objectEncoder);')
        assert calls.size() == methods.size() - 1
        return calls.collect { call ->
            String body = methods.find { it.startsWith(call + '(') }
            // Every key is written by its name, or from the key set for an encoder that has to be given it
            List<Integer> keys = body.findAll(/keysAwareEncoder\.encodeKey\([\w.]*KEYS, (\d+)\)/) { it[1] as int }
            assert body.count(' encoder.encodeKey(') == keys.size()
            return keys
        }
    }

    private static List<String> written(Closure<?> name) {
        def factory = new JsonFactory()
        def writer = new StringWriter()
        def bytes = new ByteArrayOutputStream()
        [factory.createGenerator(writer), factory.createGenerator(bytes)].each { generator ->
            generator.withCloseable {
                it.writeStartObject()
                name(it)
                it.writeNull()
                it.writeEndObject()
            }
        }
        return [writer.toString(), bytes.toString('UTF-8')]
    }

    private static boolean requiresKeys(JsonFactory factory, Closure<Encoder> encoder) {
        factory.createGenerator(new StringWriter()).withCloseable { generator ->
            def created = encoder(generator)
            assert KeysAwareEncoder.whereRequired(created) == (created.requiresKeys() ? created : null)
            return created.requiresKeys()
        }
    }

    private static String encoded(ApplicationContext context, JsonFactory factory, Argument type, Object value, Closure<Encoder> encoder) {
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        def writer = new StringWriter()
        factory.createGenerator(writer).withCloseable { generator ->
            serializer(context, type).serialize(encoder(generator), registry.newEncoderContext(Object), type, value)
        }
        return writer.toString()
    }

    private static String json(ApplicationContext context, Argument type, Object value) {
        return encoded(context, new JsonFactory(), type, value, MAPPER)
    }

    private static Throwable failure(ApplicationContext context, Argument type, Object value) {
        try {
            json(context, type, value)
        } catch (Exception e) {
            return e
        }
        throw new AssertionError('Expected a failure')
    }

    private static String outcome(ApplicationContext context, Argument type, Object value) {
        try {
            return json(context, type, value)
        } catch (Exception e) {
            return e.class.name
        }
    }

    private static Serializer serializer(ApplicationContext context, Argument type) {
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        return registry.findSerializer(type).createSpecific(registry.newEncoderContext(Object), type)
    }

    private static List<SourceGenListShape> shapes() {
        return [
            new SourceGenListShape(null, null, null),
            new SourceGenListShape([], [] as Set, []),
            new SourceGenListShape([small(1), null, small(0, ''), small(0, null)], [wide(1), wide(2, '')] as LinkedHashSet, [bean(1), null, bean(0, null)]),
            new SourceGenListShape([null], [new Wide(0, '', '', 0, small(0, null), [], null)] as Set, [new WideBean()])
        ]
    }

    private static Small small(int id, String name = 'small ' + id) {
        return new Small(id, name, id % 2 == 0)
    }

    private static Wide wide(long id, String last = 'last ' + id) {
        return new Wide(id, 'wide ' + id, 'owner ' + id, (int) id, small(1), [small(2), null], last)
    }

    private static WideBean bean(long id, String last = 'last ' + id) {
        return new WideBean(id: id, name: 'bean ' + id, rest: [small(1), null], count: null, last: last)
    }

    static class UnreadableElements implements Iterable<Small> {
        @Override
        Iterator<Small> iterator() {
            throw new SerdeException('no elements')
        }
    }

    static class GrowingBean extends WideBean {
        List<WideBean> list

        @Override
        String getName() {
            list.add(bean(3))
            return 'growing'
        }
    }

    static class ExtendedBean extends WideBean {
        String added
    }
}
