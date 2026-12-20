package io.micronaut.serde.yaml

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.json.JsonMapper
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.yaml.data.Book
import io.micronaut.serde.yaml.data.MutableBook
import io.micronaut.serde.yaml.data.Shape
import io.micronaut.serde.yaml.data.Timing
import io.micronaut.serde.yaml.data.TimedEvent
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

import java.time.Duration

@MicronautTest
class YamlObjectMapperSpec extends Specification {

    @Inject
    ApplicationContext context

    @Inject
    YamlObjectMapper mapper

    def "the mapper is available under the yaml qualifier"() {
        expect:
        context.getBean(ObjectMapper, Qualifiers.byName(YamlObjectMapper.YAML)) instanceof YamlObjectMapper
        context.getBean(JsonMapper, Qualifiers.byName(YamlObjectMapper.YAML)) instanceof YamlObjectMapper
        mapper.serdeRegistry != null
    }

    def "writeValueToTree produces the tree of the value"() {
        when:
        JsonNode node = mapper.writeValueToTree(new Book("The Stand", 454))

        then:
        node.isObject()
        node.get("title").stringValue == "The Stand"
        node.get("pages").intValue == 454

        when:
        JsonNode typed = mapper.writeValueToTree(Argument.of(Book), new Book("IT", 1138))

        then:
        typed.get("title").stringValue == "IT"

        and:
        mapper.writeValueToTree(null).isNull()
        mapper.writeValueToTree(Argument.of(Book), null).isNull()
    }

    def "readValueFromTree reads the tree"() {
        given:
        def node = JsonNode.createObjectNode([title: JsonNode.createStringNode("Dune"), pages: JsonNode.createNumberNode(412)])

        expect:
        mapper.readValueFromTree(node, Book) == new Book("Dune", 412)
        mapper.readValueFromTree(JsonNode.nullNode(), Argument.of(Book)) == null
    }

    def "updateValue merges yaml into an existing value"() {
        given:
        def book = new MutableBook(title: "Draft", pages: 1)

        when:
        mapper.updateValue(book, Argument.of(MutableBook), "pages: 300\n".bytes)

        then:
        book.title == "Draft"
        book.pages == 300

        when:
        mapper.updateValue(book, Argument.of(MutableBook), new ByteArrayInputStream("title: Final\n".bytes))

        then:
        book.title == "Final"
        book.pages == 300

        when:
        mapper.updateValueFromTree(book, JsonNode.createObjectNode([pages: JsonNode.createNumberNode(5)]))

        then:
        book.pages == 5

        when: "a null document leaves the value alone"
        mapper.updateValue(book, Argument.of(MutableBook), "null\n".bytes)

        then:
        book.title == "Final"
    }

    def "cloneWithViewClass and cloneWithConfiguration return yaml mappers"() {
        when:
        def viewed = mapper.cloneWithViewClass(Object)
        def reconfigured = mapper.cloneWithConfiguration(null, null, null)

        then:
        viewed instanceof YamlObjectMapper
        !viewed.is(mapper)
        reconfigured instanceof YamlObjectMapper
        reconfigured.writeValueAsString(new Book("A", 1)) == "title: A\npages: 1\n"
    }

    def "cloneWithConfiguration applies a different yaml configuration"() {
        given:
        def configuration = new SerdeYamlConfiguration()
        configuration.writeFeatures.writeStyle = SerdeYamlConfiguration.WriteStyle.FLOW

        when:
        def flow = mapper.cloneWithConfiguration(configuration)

        then:
        flow.yamlConfiguration.is(configuration)
        flow.writeValueAsString(new Book("A", 1)) == "{title: A, pages: 1}\n"
        mapper.writeValueAsString(new Book("A", 1)) == "title: A\npages: 1\n"
    }

    def "a list property of a value nested in a map serializes (#1505)"() {
        given:
        def root = new Shape(type: 'object')
            .addProperty('s', new Shape(type: 'integer', values: [1, 2]))
            .addProperty('t', new Shape(type: 'integer', values: [3]))

        when:
        String yaml = mapper.writeValueAsString(root)

        then:
        yaml == """type: object
properties:
  s:
    type: integer
    values:
    - 1
    - 2
  t:
    type: integer
    values:
    - 3
"""
        mapper.readValue(yaml, Shape).properties.t.values == [3]
    }

    def "a duration in seconds keeps its nanoseconds and one in milliseconds stays an integer"() {
        given:
        def value = new Timing(Duration.ofSeconds(1700000000, 123456789), Duration.ofMillis(123))

        expect: 'the decimal is read with its digits rather than as the double it parses to'
        mapper.readValue(mapper.writeValueAsBytes(value), Timing) == value
        mapper.readValue('seconds: 1700000000.123456789\nmillis: 123\n'.getBytes('UTF-8'), Timing) == value
    }

    def "a duration in seconds keeps its nanoseconds before and after the subtype discriminator: #yaml"() {
        expect:
        mapper.readValue(yaml.getBytes('UTF-8'), TimedEvent).after() == Duration.ofSeconds(1700000000, 123456789)

        where:
        yaml << ['type: started\nafter: 1700000000.123456789\n', 'after: 1700000000.123456789\ntype: started\n']
    }

    def "a single element sequence is a duration when single value arrays are unwrapped"() {
        given:
        def ctx = ApplicationContext.run(['micronaut.serde.deserialization.unwrap-single-value-arrays': true])
        def yaml = ctx.getBean(YamlObjectMapper)

        when:
        def read = yaml.readValue('seconds: [1.5]\nmillis: [123]\n'.getBytes('UTF-8'), Timing)

        then:
        read == new Timing(Duration.ofMillis(1500), Duration.ofMillis(123))

        cleanup:
        ctx.close()
    }

    def "a single element sequence is rejected as a duration when single value arrays are not unwrapped"() {
        given:
        def ctx = ApplicationContext.run(['micronaut.serde.deserialization.unwrap-single-value-arrays': false])
        def yaml = ctx.getBean(YamlObjectMapper)

        when:
        yaml.readValue('seconds: 1\nmillis: [123]\n'.getBytes('UTF-8'), Timing)

        then:
        thrown(SerdeException)

        cleanup:
        ctx.close()
    }
}
