package io.micronaut.serde.jackson

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.json.JsonMapper
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.config.SerializationConfiguration

/**
 * The fast paths of generated enums and beans, and the serdes of a specific mapper cloned with another configuration.
 */
class SerdeFastPathSpec extends JsonCompileSpec {

    void "enum values honour the escaping of the generator"() {
        given:
        def context = buildContext('test.Season', '''
package test;

import io.micronaut.serde.annotation.Serdeable;

@Serdeable
public enum Season {
    ÉTÉ, HIVER
}
''', true, ['micronaut.serde.jackson.json-write-features.ESCAPE_NON_ASCII': 'true'])
        def season = context.classLoader.loadClass('test.Season').getEnumConstants()[0]

        expect:
        jsonMapper.writeValueAsString(season) == '"\\u00C9T\\u00C9"'

        cleanup:
        context.close()
    }

    void "generated enums are read from a tree and from a stream alike"() {
        given:
        def context = buildContext('test.Holder', '''
package test;

import io.micronaut.serde.annotation.Serdeable;
import java.util.List;

@Serdeable
public record Holder(List<Status> statuses) {
}

@Serdeable
enum Status {
    NEW, OLD
}
''', true, [:])
        def type = argumentOf(context, 'test.Holder')
        def json = '{"statuses":["OLD","NEW","OLD"]}'

        when:
        def fromStream = jsonMapper.readValue(json, type)
        def fromTree = jsonMapper.readValueFromTree(jsonMapper.readValue(json, io.micronaut.json.tree.JsonNode), type)

        then:
        fromStream.statuses()*.name() == ['OLD', 'NEW', 'OLD']
        fromTree.statuses()*.name() == ['OLD', 'NEW', 'OLD']

        cleanup:
        context.close()
    }

    void "a generated bean read through an alias reports a duplicate under the alias"() {
        given:
        def context = buildContext('test.Person', '''
package test;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.micronaut.serde.annotation.Serdeable;

@Serdeable
public class Person {
    @JsonAlias("nickname")
    private String name;
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}
''', true, ['micronaut.serde.deserialization.fail-on-duplicate-properties': true])
        def type = argumentOf(context, 'test.Person')

        expect:
        jsonMapper.readValue('{"nickname":"Jo"}', type).name == 'Jo'

        when:
        jsonMapper.readValue('{"name":"A","nickname":"B"}', type)

        then:
        def e = thrown(Exception)
        e.message.contains('nickname')

        cleanup:
        context.close()
    }

    void "a generated enum deserializer uses a user string deserializer"() {
        given:
        def context = buildContext('test.Status', '''
package test;

import io.micronaut.context.annotation.Primary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.io.IOException;

@Serdeable
public enum Status {
    NEW, OLD
}

@Singleton
@Primary
class RenamingStringDeserializer implements Deserializer<String> {
    @Override
    public String deserialize(Decoder decoder, DecoderContext context, Argument<? super String> type) throws IOException {
        String value = decoder.decodeString();
        return "NEW".equals(value) ? "OLD" : value;
    }
}
''', true, [:])
        def type = argumentOf(context, 'test.Status')

        expect:
        jsonMapper.readValue('"NEW"', type).name() == 'OLD'

        cleanup:
        context.close()
    }

    void "a generated enum deserializer uses a user string deserializer whose specific deserializer is another class"() {
        given:
        def context = buildContext('test.Status', '''
package test;

import io.micronaut.context.annotation.Primary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.io.IOException;

@Serdeable
public enum Status {
    NEW, OLD
}

@Singleton
@Primary
class CustomizableStringDeserializer implements Deserializer<String> {
    @Override
    public Deserializer<String> createSpecific(DecoderContext context, Argument<? super String> type) {
        return new RenamingStringDeserializer();
    }

    @Override
    public String deserialize(Decoder decoder, DecoderContext context, Argument<? super String> type) throws IOException {
        throw new IOException("Specific deserializer expected");
    }
}

class RenamingStringDeserializer implements Deserializer<String> {
    @Override
    public String deserialize(Decoder decoder, DecoderContext context, Argument<? super String> type) throws IOException {
        String value = decoder.decodeString();
        return "NEW".equals(value) ? "OLD" : value;
    }
}
''', true, [:])
        def type = argumentOf(context, 'test.Status')

        expect:
        jsonMapper.readValue('"NEW"', type).name() == 'OLD'

        cleanup:
        context.close()
    }

    void "a generated enum deserializer uses a user string deserializer created with the context"() {
        given:
        def context = buildContext('test.Status', '''
package test;

import io.micronaut.context.annotation.Parameter;
import io.micronaut.context.annotation.Primary;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.annotation.Serdeable;
import java.io.IOException;

@Serdeable
public enum Status {
    NEW, OLD
}

@Prototype
@Primary
class RenamingStringDeserializer implements Deserializer<String> {
    RenamingStringDeserializer(@Parameter DecoderContext context, @Parameter Argument<?> type) {
    }

    @Override
    public String deserialize(Decoder decoder, DecoderContext context, Argument<? super String> type) throws IOException {
        String value = decoder.decodeString();
        return "NEW".equals(value) ? "OLD" : value;
    }
}
''', true, [:])
        def type = argumentOf(context, 'test.Status')

        expect:
        // the registry resolves the built-in string serde over a string deserializer created with the context, as on
        // 3.3.x, and the enum reads its values with the same string deserializer as a string property
        jsonMapper.readValue('"NEW"', type).name() == jsonMapper.readValue('"NEW"', String)

        cleanup:
        context.close()
    }

    void "a specific mapper cloned with another configuration resolves its serdes again"() {
        given:
        def context = ApplicationContext.run()
        def unwrappingContext = ApplicationContext.run(['micronaut.serde.serialization.write-single-elem-arrays-unwrapped': true])
        def unwrapping = unwrappingContext.getBean(SerializationConfiguration)
        def type = Argument.mapOf(String, Object)
        JsonMapper specific = context.getBean(JsonMapper).createSpecific(type)
        def value = [items: [[1]]]

        when:
        specific.writeValueAsString(type, value)
        def warmedClone = ((ObjectMapper) specific).cloneWithConfiguration(null, unwrapping, null)
        def freshClone = ((ObjectMapper) context.getBean(JsonMapper).createSpecific(type)).cloneWithConfiguration(null, unwrapping, null)

        then:
        warmedClone.writeValueAsString(type, value) == freshClone.writeValueAsString(type, value)
        warmedClone.writeValueAsString(type, value) != '{"items":[[1]]}'

        cleanup:
        context.close()
        unwrappingContext.close()
    }

    void "enum values honour every escaping feature of the generator"() {
        given:
        def context = buildContext('test.Path', '''
package test;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.serde.annotation.Serdeable;

@Serdeable
public enum Path {
    @JsonProperty("a/b") SLASHED
}
''', true, ['micronaut.serde.jackson.json-write-features.ESCAPE_FORWARD_SLASHES': 'true'])
        def path = context.classLoader.loadClass('test.Path').getEnumConstants()[0]

        expect:
        jsonMapper.writeValueAsString(path) == '"a\\/b"'

        cleanup:
        context.close()
    }

    void "wrapped CopyOnWriteArrayList preserves snapshot iteration when backing list shrinks mid-serialization"() {
        given:
        def context = buildContext('test.Item', '''
package test;

import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Serdeable
public record Item(String value) {
    public static CopyOnWriteArrayList<Item> backing;
}

@Singleton
class ShrinkingItemSerializer implements Serializer<Item> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Item> type, Item value) throws IOException {
        encoder.encodeString(value.value());
        if (Item.backing != null && "first".equals(value.value())) {
            Item.backing.remove(Item.backing.size() - 1);
        }
    }
}
''', true, [:])
        def itemClass = context.classLoader.loadClass('test.Item')
        def copyOnWriteItems = new java.util.concurrent.CopyOnWriteArrayList([
            itemClass.getDeclaredConstructor(String).newInstance('first'),
            itemClass.getDeclaredConstructor(String).newInstance('second'),
            itemClass.getDeclaredConstructor(String).newInstance('third')
        ])
        itemClass.getDeclaredField('backing').set(null, copyOnWriteItems)
        def wrappedItems = Collections.unmodifiableList(copyOnWriteItems)

        def copyOnWriteStrings = new java.util.concurrent.CopyOnWriteArrayList(['first', 'second', 'third'])
        def wrappedStrings = Collections.unmodifiableList(copyOnWriteStrings)
        def registry = context.getBean(io.micronaut.serde.SerdeRegistry)
        def stringListArg = Argument.listOf(String)
        def encoderContext = registry.newEncoderContext(null)
        def stringListSerializer = registry.findSerializer(stringListArg).createSpecific(encoderContext, stringListArg)
        def stringOut = new ByteArrayOutputStream()
        def generator = new tools.jackson.core.json.JsonFactory().createGenerator(stringOut)
        def baseEncoder = JacksonEncoder.create(generator, io.micronaut.serde.LimitingStream.DEFAULT_LIMITS)
        def mutatingEncoder = new io.micronaut.serde.Encoder() {
            @Delegate
            io.micronaut.serde.Encoder delegate = baseEncoder

            @Override
            io.micronaut.serde.Encoder encodeArray(Argument<?> type) {
                def child = baseEncoder.encodeArray(type)
                return new io.micronaut.serde.Encoder() {
                    @Delegate
                    io.micronaut.serde.Encoder childDelegate = child

                    @Override
                    void encodeString(String value) throws IOException {
                        child.encodeString(value)
                        if (value == 'first') {
                            copyOnWriteStrings.remove(copyOnWriteStrings.size() - 1)
                        }
                    }
                }
            }
        }

        when:
        def itemsJson = jsonMapper.writeValueAsString(Argument.listOf(itemClass), wrappedItems)
        stringListSerializer.serialize(mutatingEncoder, encoderContext, stringListArg, wrappedStrings)
        generator.close()

        then:
        itemsJson == '["first","second","third"]'
        copyOnWriteItems.size() == 2
        stringOut.toString('UTF-8') == '["first","second","third"]'
        copyOnWriteStrings.size() == 2

        cleanup:
        itemClass.getDeclaredField('backing').set(null, null)
        context.close()
    }

    void "existing mapper honors live prettyPrint and jsonViewEnabled configuration changes"() {
        given:
        def context = buildContext('test.ViewedBean', '''
package test;

import com.fasterxml.jackson.annotation.JsonView;
import io.micronaut.serde.annotation.Serdeable;

public class ViewedBean {
    public interface Summary {}
    public interface Detail extends Summary {}

    @Serdeable
    public static class Payload {
        @JsonView(Summary.class)
        private String summary;
        @JsonView(Detail.class)
        private String detail;

        public String getSummary() { return summary; }
        public void setSummary(String summary) { this.summary = summary; }
        public String getDetail() { return detail; }
        public void setDetail(String detail) { this.detail = detail; }
    }
}
''', true, [:])
        def summaryView = context.classLoader.loadClass('test.ViewedBean$Summary')
        def payloadClass = context.classLoader.loadClass('test.ViewedBean$Payload')
        def viewedArg = Argument.of(
            payloadClass,
            'payload',
            new io.micronaut.inject.annotation.MutableAnnotationMetadata().tap {
                addAnnotation('com.fasterxml.jackson.annotation.JsonView', [value: summaryView])
            }
        )
        def baseSerdeConfig = context.getBean(io.micronaut.serde.config.SerdeConfiguration)
        boolean liveViewsEnabled = false
        def mutableSerdeConfig = new io.micronaut.serde.config.SerdeConfiguration() {
            @Delegate
            io.micronaut.serde.config.SerdeConfiguration delegate = baseSerdeConfig

            @Override
            boolean isJsonViewEnabled() {
                return liveViewsEnabled
            }
        }
        def jacksonConfig = new SerdeJacksonConfiguration()
        def mapper = new JacksonJsonMapper(context.getBean(io.micronaut.serde.SerdeRegistry), mutableSerdeConfig, jacksonConfig)
        def input = '{"summary":"ok","detail":"secret"}'

        expect:
        mapper.writeValueAsString([a: 1]) == '{"a":1}'
        mapper.readValue(input, viewedArg).detail == 'secret'

        when:
        jacksonConfig.setPrettyPrint(true)
        liveViewsEnabled = true
        def pretty = mapper.writeValueAsString([a: 1])
        def filteredRead = mapper.readValue(input, viewedArg)
        def updatedTarget = payloadClass.getDeclaredConstructor().newInstance()
        mapper.updateValue(updatedTarget, viewedArg, input.bytes)

        then:
        pretty.contains('\n')
        filteredRead.summary == 'ok'
        filteredRead.detail == null
        updatedTarget.summary == 'ok'
        updatedTarget.detail == null

        cleanup:
        context.close()
    }

    void "writeValueAsBytes handles multi-chunk payloads accurately"() {
        given:
        def context = ApplicationContext.run()
        def mapper = context.getBean(JsonMapper)
        List<String> items = (0..<1000).collect { ("entry-" + it + "-" + ('x' * 40)).toString() }
        def arg = Argument.listOf(String)

        when:
        byte[] bytes = mapper.writeValueAsBytes(arg, items)
        List<String> roundTrip = mapper.readValue(bytes, arg)

        then:
        bytes.length > 40_000
        roundTrip == items

        cleanup:
        context.close()
    }
}
