package io.micronaut.serde.jackson

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.annotation.Internal
import io.micronaut.core.type.Argument
import io.micronaut.inject.annotation.MutableAnnotationMetadata
import io.micronaut.json.JsonMapper
import io.micronaut.serde.Decoder
import io.micronaut.serde.Deserializer
import io.micronaut.serde.Encoder
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.Serde
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.Serializer
import io.micronaut.serde.UpdatingDeserializer
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.annotation.SerdeableGenerated
import io.micronaut.serde.config.SerdeConfiguration
import io.micronaut.serde.config.SerializationConfiguration
import io.micronaut.serde.config.annotation.SerdeConfig
import io.micronaut.serde.exceptions.SerdeException
import jakarta.inject.Singleton

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The serdes a mapper keeps between documents.
 */
class MapperSerdeCacheSpec extends JsonCompileSpec {

    void "a user serde whose specific serde keeps the context is not reused by the next document"() {
        given:
        def context = buildContext('test.Token', '''
package test;

import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import jakarta.inject.Singleton;
import java.io.IOException;

public record Token(String value) {
}

@Singleton
class TokenSerializer implements Serializer<Token> {
    @Override
    public Serializer<Token> createSpecific(EncoderContext context, Argument<? extends Token> type) {
        return new Specific(context);
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Token> type, Token value) throws IOException {
        throw new IOException("Specific serializer expected");
    }

    private record Specific(EncoderContext createdWith) implements Serializer<Token> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Token> type, Token value) throws IOException {
            if (createdWith != context) {
                throw new IOException("Used with the context of another document");
            }
            encoder.encodeString(value.value());
        }
    }
}
''', true, [:])
        def token = context.classLoader.loadClass('test.Token').newInstance('a')

        expect:
        jsonMapper.writeValueAsString(token) == '"a"'
        jsonMapper.writeValueAsString(token) == '"a"'

        cleanup:
        context.close()
    }

    void "documents written in parallel with a user serde keeping the context each use their own"() {
        given:
        def context = buildContext('test.Holder', '''
package test;

import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.List;

@Serdeable
public record Holder(String name, List<Token> tokens) {
}

record Token(String value) {
}

@Singleton
class TokenSerializer implements Serializer<Token> {
    @Override
    public Serializer<Token> createSpecific(EncoderContext context, Argument<? extends Token> type) {
        return new Specific(context);
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Token> type, Token value) throws IOException {
        throw new IOException("Specific serializer expected");
    }

    private record Specific(EncoderContext createdWith) implements Serializer<Token> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Token> type, Token value) throws IOException {
            if (createdWith != context) {
                throw new IOException("Used with the context of another document");
            }
            encoder.encodeString(value.value());
        }
    }
}
''', true, [:])
        def holderClass = context.classLoader.loadClass('test.Holder')
        def tokenClass = context.classLoader.loadClass('test.Token')
        def pool = java.util.concurrent.Executors.newFixedThreadPool(8)

        when:
        def results = pool.invokeAll((1..400).collect { i ->
            (java.util.concurrent.Callable<Boolean>) {
                def holder = holderClass.newInstance("h$i".toString(), [tokenClass.newInstance("a$i".toString()), tokenClass.newInstance("b$i".toString())])
                jsonMapper.writeValueAsString(holder) == "{\"name\":\"h$i\",\"tokens\":[\"a$i\",\"b$i\"]}"
            }
        }).collect { it.get() }

        then:
        results.every()

        cleanup:
        pool.shutdown()
        context.close()
    }

    @spock.lang.Unroll
    void "a runtime #shape holding a user serde that keeps the context stays bound when it is reused (#direction)"() {
        given:
        def context = buildContext('test.Holder', '''
package test;

import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.io.IOException;

@Serdeable
public class Holder {
    private Token token;
    public Token getToken() { return token; }
    public void setToken(Token token) { this.token = token; }
}

record Token(String value) {
}

@Serdeable
@com.fasterxml.jackson.annotation.JsonTypeInfo(use = com.fasterxml.jackson.annotation.JsonTypeInfo.Id.NAME, property = "type")
@com.fasterxml.jackson.annotation.JsonSubTypes({
    @com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = Circle.class, name = "circle"),
    @com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = Square.class, name = "square")
})
interface Shape {
}

@Serdeable
record Circle(Token token) implements Shape {
}

@Serdeable
record Square(String side) implements Shape {
}

@Serdeable
record Inner(Token token) {
}

@Serdeable
record Wrapper(@com.fasterxml.jackson.annotation.JsonUnwrapped Inner inner) {
}

@Serdeable
class First {
    private Token token;
    private Second second;
    public Token getToken() { return token; }
    public void setToken(Token token) { this.token = token; }
    public Second getSecond() { return second; }
    public void setSecond(Second second) { this.second = second; }
}

@Serdeable
class Second {
    private First first;
    public First getFirst() { return first; }
    public void setFirst(First first) { this.first = first; }
}

@Singleton
class TokenSerde implements Serializer<Token>, Deserializer<Token> {
    @Override
    public Serializer<Token> createSpecific(EncoderContext context, Argument<? extends Token> type) {
        return new Specific(context);
    }

    @Override
    public Deserializer<Token> createSpecific(DecoderContext context, Argument<? super Token> type) {
        return new SpecificDeserializer(context);
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Token> type, Token value) throws IOException {
        throw new IOException("Specific serializer expected");
    }

    @Override
    public Token deserialize(Decoder decoder, DecoderContext context, Argument<? super Token> type) throws IOException {
        throw new IOException("Specific deserializer expected");
    }

    private record Specific(EncoderContext createdWith) implements Serializer<Token> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Token> type, Token value) throws IOException {
            encoder.encodeString(value.value());
        }
    }

    private record SpecificDeserializer(DecoderContext createdWith) implements Deserializer<Token> {
        @Override
        public Token deserialize(Decoder decoder, DecoderContext context, Argument<? super Token> type) throws IOException {
            return new Token(decoder.decodeString());
        }
    }
}
''', true, [
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def registry = context.getBean(io.micronaut.serde.SerdeRegistry)
        def types = documentTypes.collect { argumentOf(context, it) }

        expect: 'the second document reuses the cached beans, and is still marked bound so that a mapper does not cache it'
        types.every { type ->
            def documentContext = direction == 'serialize' ? registry.newEncoderContext(null) : registry.newDecoderContext(null)
            // the runtime bean serdes, which keep the bean of a type between documents
            if (direction == 'serialize') {
                context.getBean(io.micronaut.serde.support.serializers.ObjectSerializer).createSpecific(documentContext, type)
            } else {
                context.getBean(io.micronaut.serde.support.deserializers.ObjectDeserializer).createSpecific(documentContext, type)
            }
            io.micronaut.serde.util.DocumentContextTracker.isDocumentBound(documentContext)
        }

        cleanup:
        context.close()

        where:
        [direction, shape, documentTypes] << [['serialize', 'deserialize'], [
            ['bean', ['test.Holder', 'test.Holder']],
            ['subtyped bean', ['test.Shape', 'test.Shape']],
            ['unwrapped creator parameter', ['test.Wrapper', 'test.Wrapper']],
            ['cycle of beans', ['test.First', 'test.Second']]
        ]].combinations()
            // a subtyped bean is written by the serializer of each value's runtime type, resolved when it is written
            .findAll { d, s -> !(d == 'serialize' && s[0] == 'subtyped bean') }
            .collect { d, s -> [d, s[0], s[1]] }
    }

    @spock.lang.Unroll
    void "an element type variable and a declared element type are cached apart (#order)"() {
        given:
        def context = buildContext('test.Base', '''
package test;

import io.micronaut.serde.annotation.Serdeable;

@Serdeable
public class Base {
    private String name;
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}

@Serdeable
class Child extends Base {
    private String extra;
    public String getExtra() { return extra; }
    public void setExtra(String extra) { this.extra = extra; }
}
''', true, [
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def base = context.classLoader.loadClass('test.Base')
        def child = context.classLoader.loadClass('test.Child').newInstance()
        child.name = 'a'
        child.extra = 'x'
        def byRuntimeType = Argument.of(List, base)
        def byDeclaredType = Argument.listOf(base)
        def arguments = order == 'type variable first' ? [byRuntimeType, byDeclaredType] : [byDeclaredType, byRuntimeType]

        expect: 'each argument keeps the serializer of its own shape'
        (1..2).every {
            arguments.every { argument ->
                jsonMapper.writeValueAsString(argument, [child]) == (argument.is(byRuntimeType) ? '[{"name":"a","extra":"x"}]' : '[{"name":"a"}]')
            }
        }

        cleanup:
        context.close()

        where:
        order << ['type variable first', 'declared type first']
    }

    void "a polymorphic type with a generic subtype resolves that subtype with the context of each document"() {
        given:
        def context = buildContext('test.Result', '''
package test;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.io.IOException;

@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = Ok.class, name = "ok"),
    @JsonSubTypes.Type(value = Err.class, name = "err")
})
public sealed interface Result<T> permits Ok, Err {
}

@Serdeable
record Ok<T>(T value) implements Result<T> {
}

@Serdeable
record Err(String message) implements Result<Object> {
}

record Token(String value) {
}

@Singleton
class TokenDeserializer implements Deserializer<Token> {
    @Override
    public Deserializer<Token> createSpecific(DecoderContext context, Argument<? super Token> type) {
        return new Specific(context);
    }

    @Override
    public Token deserialize(Decoder decoder, DecoderContext context, Argument<? super Token> type) throws IOException {
        throw new IOException("Specific deserializer expected");
    }

    private record Specific(DecoderContext createdWith) implements Deserializer<Token> {
        @Override
        public Token deserialize(Decoder decoder, DecoderContext context, Argument<? super Token> type) throws IOException {
            if (createdWith != context) {
                throw new IOException("Used with the context of another document");
            }
            return new Token(decoder.decodeString());
        }
    }
}
''', true, [
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def type = Argument.of(context.classLoader.loadClass('test.Result'), context.classLoader.loadClass('test.Token'))

        when: 'the first document needs no generic subtype, the second does'
        def err = jsonMapper.readValue('{"type":"err","message":"m"}', type)
        def ok = jsonMapper.readValue('{"type":"ok","value":"v"}', type)

        then:
        err.message() == 'm'
        ok.value().value() == 'v'

        cleanup:
        context.close()
    }

    void "a type variable is not served the cached serializer of its concrete type"() {
        given:
        def context = buildContext('test.Base', '''
package test;

import io.micronaut.core.annotation.Introspected;

@Introspected
public class Base {
    private String name;
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}

@Introspected
class Child extends Base {
    private int age;
    public int getAge() { return age; }
    public void setAge(int age) { this.age = age; }
}
''', true, [
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def base = context.classLoader.loadClass('test.Base')
        def child = context.classLoader.loadClass('test.Child').newInstance()
        child.name = 'n'
        child.age = 3
        Argument variable = Argument.ofTypeVariable(base, 'x')

        when:
        def concrete = jsonMapper.writeValueAsString(Argument.of(base, 'x'), child)
        def runtime = jsonMapper.writeValueAsString(variable, child)

        then: 'the declared type writes its own properties, the type variable the properties of the runtime type'
        !concrete.contains('"age"')
        runtime.contains('"age":3')
        runtime.contains('"name":"n"')

        cleanup:
        context.close()
    }

    void "a user serde in a package of Micronaut Serialization is still a user serde"() {
        given:
        def context = buildContext('io.micronaut.serde.extensions.Token', '''
package io.micronaut.serde.extensions;

import io.micronaut.context.annotation.Primary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.io.IOException;

public record Token(String value) {
}

@Serdeable
enum Status {
    NEW, OLD
}

@Singleton
class TokenSerializer implements Serializer<Token> {
    @Override
    public Serializer<Token> createSpecific(EncoderContext context, Argument<? extends Token> type) {
        return new Specific(context);
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Token> type, Token value) throws IOException {
        throw new IOException("Specific serializer expected");
    }

    private record Specific(EncoderContext createdWith) implements Serializer<Token> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Token> type, Token value) throws IOException {
            if (createdWith != context) {
                throw new IOException("Used with the context of another document");
            }
            encoder.encodeString(value.value());
        }
    }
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
        def token = context.classLoader.loadClass('io.micronaut.serde.extensions.Token').newInstance('a')
        def status = argumentOf(context, 'io.micronaut.serde.extensions.Status')

        expect:
        jsonMapper.writeValueAsString(token) == '"a"'
        jsonMapper.writeValueAsString(token) == '"a"'
        jsonMapper.readValue('"NEW"', status).name() == 'OLD'

        cleanup:
        context.close()
    }

    void "a typed collection is read with a cached deserializer"() {
        given:
        def context = ApplicationContext.run()
        def mapper = context.getBean(JsonMapper)
        def type = Argument.of(ArrayList, Integer)

        when:
        mapper.readValue('[1]', type)

        then:
        mapper.@serdeCache.@deserializers.get(type) != null
        mapper.readValue('[1,2]', type) == [1, 2]

        cleanup:
        context.close()
    }

    void "deferred createSpecific uses the mapper registry when it overrides the document context"() {
        given:
        def context = ApplicationContext.run([
            'spec.name': 'jacksonDeferredRegistryOverride',
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def baseRegistry = context.getBean(SerdeRegistry)
        def overridingRegistry = new OverridingJacksonRegistry(baseRegistry)
        def overridingMapper = new JacksonJsonMapper(
            overridingRegistry,
            context.getBean(SerdeConfiguration),
            context.getBean(SerdeJacksonConfiguration)
        )
        JacksonOverrideWaveState.MAPPER.set(overridingMapper)
        JacksonOverrideWaveState.SPECIFIC.set(null)
        JacksonOverrideWaveState.SPECIFIC_REGISTRY_ONLY.set(null)

        when: 'createSpecific is deferred during an active initialization wave'
        overridingMapper.readValue('{"trigger":"go"}', JacksonOverrideWaveHolder)
        JsonMapper specific = JacksonOverrideWaveState.SPECIFIC.get()
        JsonMapper registryOnly = JacksonOverrideWaveState.SPECIFIC_REGISTRY_ONLY.get()

        then:
        specific != null
        specific.writeValueAsString(new JacksonOverrideTarget(name: 'a')) == '"overridden:a"'
        specific.writeValueAsString(new JacksonOverrideTarget(name: 'b')) == '"overridden:b"'
        overridingRegistry.serializerLookups.get() == 2
        specific.readValue('"x"', JacksonOverrideTarget).name == 'overridden-read:x'
        specific.readValue('"z"', JacksonOverrideTarget).name == 'overridden-read:z'
        overridingRegistry.deserializerLookups.get() == 2
        specific.@serdeCache.size() == 0

        when: 'updating an existing instance through the deferred specific mapper'
        def existing = new JacksonOverrideTarget(name: 'before')
        ((ObjectMapper) specific).updateValue(existing, Argument.of(JacksonOverrideTarget), '"y"'.bytes)

        then:
        existing.name == 'overridden-update:y'
        overridingRegistry.deserializerLookups.get() == 3
        overridingMapper.writeValueAsString(new JacksonOverrideTarget(name: 'plain')) == '{"name":"plain"}'

        when: 'using a deferred specific mapper when the document context throws SerdeException on lookup'
        def existingRegistryOnly = new JacksonRegistryOnlyTarget(name: 'before')
        def regOut1 = registryOnly.writeValueAsString(new JacksonRegistryOnlyTarget(name: 'r1'))
        def regOut2 = registryOnly.writeValueAsString(new JacksonRegistryOnlyTarget(name: 'r2'))
        def regIn1 = registryOnly.readValue('"r3"', JacksonRegistryOnlyTarget)
        def regIn2 = registryOnly.readValue('"r4"', JacksonRegistryOnlyTarget)
        ((ObjectMapper) registryOnly).updateValue(existingRegistryOnly, Argument.of(JacksonRegistryOnlyTarget), '"r5"'.bytes)

        then:
        registryOnly != null
        regOut1 == '"registry-only:r1"'
        regOut2 == '"registry-only:r2"'
        overridingRegistry.registryOnlySerializerLookups.get() == 2
        regIn1.name == 'registry-only-read:r3'
        regIn2.name == 'registry-only-read:r4'
        existingRegistryOnly.name == 'registry-only-update:r5'
        overridingRegistry.registryOnlyDeserializerLookups.get() == 3
        registryOnly.@serdeCache.size() == 0

        cleanup:
        JacksonOverrideWaveState.MAPPER.set(null)
        JacksonOverrideWaveState.SPECIFIC.set(null)
        JacksonOverrideWaveState.SPECIFIC_REGISTRY_ONLY.set(null)
        context.close()
    }

    void "deferred createSpecific falls back to document context like eager createSpecific when mapper registry throws"() {
        given:
        def context = ApplicationContext.run([
            'spec.name': 'jacksonDeferredRegistryFallback',
            'micronaut.serde.serialization.disable-generated-serializer': true,
            'micronaut.serde.deserialization.disable-generated-deserializer': true
        ])
        def baseRegistry = context.getBean(SerdeRegistry)
        def throwingRegistry = new ThrowingJacksonRegistry(baseRegistry)
        def throwingMapper = new JacksonJsonMapper(
            throwingRegistry,
            context.getBean(SerdeConfiguration),
            context.getBean(SerdeJacksonConfiguration)
        )
        JacksonFallbackWaveState.MAPPER.set(throwingMapper)
        JacksonFallbackWaveState.LOOKUP_FAIL.set(null)
        JacksonFallbackWaveState.CREATE_SPECIFIC_FAIL.set(null)
        JacksonFallbackWaveState.IO_FAIL.set(null)

        when: 'specializing the same types outside an initialization wave (eager) and inside one (deferred)'
        JsonMapper eagerLookupFail = throwingMapper.createSpecific(Argument.of(JacksonFallbackTarget))
        JsonMapper eagerCreateFail = throwingMapper.createSpecific(Argument.of(JacksonCreateSpecificFailTarget))
        JsonMapper eagerIoFail = throwingMapper.createSpecific(Argument.of(JacksonIoFailTarget))
        throwingMapper.readValue('{"trigger":"go"}', JacksonFallbackWaveHolder)
        JsonMapper deferredLookupFail = JacksonFallbackWaveState.LOOKUP_FAIL.get()
        JsonMapper deferredCreateFail = JacksonFallbackWaveState.CREATE_SPECIFIC_FAIL.get()
        JsonMapper deferredIoFail = JacksonFallbackWaveState.IO_FAIL.get()

        then: 'lookup failures produce identical results on write, read, and update'
        deferredLookupFail != null
        deferredLookupFail.writeValueAsString(new JacksonFallbackTarget(name: 'alpha')) ==
            eagerLookupFail.writeValueAsString(new JacksonFallbackTarget(name: 'alpha'))
        deferredLookupFail.writeValueAsString(new JacksonFallbackTarget(name: 'alpha')) == '{"name":"alpha"}'
        deferredLookupFail.readValue('{"name":"beta"}', JacksonFallbackTarget).name ==
            eagerLookupFail.readValue('{"name":"beta"}', JacksonFallbackTarget).name
        deferredLookupFail.readValue('{"name":"beta"}', JacksonFallbackTarget).name == 'beta'

        when: 'a subsequent call uses an annotated Argument of the same type after an unannotated fallback'
        def annotatedFallbackArg = annotatedJacksonFallbackArgument()
        def eagerAnnotatedOut = eagerLookupFail.writeValueAsString(annotatedFallbackArg, new JacksonFallbackTarget(name: 'alpha', secret: 'hidden'))
        def deferredAnnotatedOut = deferredLookupFail.writeValueAsString(annotatedFallbackArg, new JacksonFallbackTarget(name: 'alpha', secret: 'hidden'))
        def eagerAnnotatedIn = eagerLookupFail.readValue('{"name":"beta","secret":"hidden"}', annotatedFallbackArg)
        def deferredAnnotatedIn = deferredLookupFail.readValue('{"name":"beta","secret":"hidden"}', annotatedFallbackArg)

        then: 'the fallback is not cached under the unannotated type key and respects caller annotations'
        deferredAnnotatedOut == eagerAnnotatedOut
        deferredAnnotatedOut == '{"name":"alpha"}'
        deferredAnnotatedIn.name == eagerAnnotatedIn.name
        deferredAnnotatedIn.name == 'beta'
        eagerAnnotatedIn.secret == null
        deferredAnnotatedIn.secret == null
        deferredLookupFail.@serdeCache.size() == 0

        when: 'updating an existing instance through eager and deferred mappers on lookup failure'
        def eagerExisting = new JacksonFallbackTarget(name: 'before')
        def deferredExisting = new JacksonFallbackTarget(name: 'before')
        ((ObjectMapper) eagerLookupFail).updateValue(eagerExisting, Argument.of(JacksonFallbackTarget), '{"name":"gamma"}'.bytes)
        ((ObjectMapper) deferredLookupFail).updateValue(deferredExisting, Argument.of(JacksonFallbackTarget), '{"name":"gamma"}'.bytes)

        then:
        deferredExisting.name == eagerExisting.name
        deferredExisting.name == 'gamma'

        and: 'createSpecific failures also fall back identically on write, read, and update'
        deferredCreateFail != null
        deferredCreateFail.writeValueAsString(new JacksonCreateSpecificFailTarget(name: 'c1')) ==
            eagerCreateFail.writeValueAsString(new JacksonCreateSpecificFailTarget(name: 'c1'))
        deferredCreateFail.writeValueAsString(new JacksonCreateSpecificFailTarget(name: 'c1')) == '{"name":"c1"}'
        deferredCreateFail.readValue('{"name":"c2"}', JacksonCreateSpecificFailTarget).name ==
            eagerCreateFail.readValue('{"name":"c2"}', JacksonCreateSpecificFailTarget).name
        deferredCreateFail.readValue('{"name":"c2"}', JacksonCreateSpecificFailTarget).name == 'c2'

        when: 'updating an existing instance on createSpecific failure'
        def eagerCreateExisting = new JacksonCreateSpecificFailTarget(name: 'before')
        def deferredCreateExisting = new JacksonCreateSpecificFailTarget(name: 'before')
        ((ObjectMapper) eagerCreateFail).updateValue(eagerCreateExisting, Argument.of(JacksonCreateSpecificFailTarget), '{"name":"c3"}'.bytes)
        ((ObjectMapper) deferredCreateFail).updateValue(deferredCreateExisting, Argument.of(JacksonCreateSpecificFailTarget), '{"name":"c3"}'.bytes)

        then:
        deferredCreateExisting.name == eagerCreateExisting.name
        deferredCreateExisting.name == 'c3'

        when: 'serialization itself fails after specialization succeeds'
        eagerIoFail.writeValueAsString(new JacksonIoFailTarget(name: 'boom'))

        then: 'eager serialize failure propagates'
        def eagerSerEx = thrown(SerdeException)
        eagerSerEx.message.contains('serialize boom')

        when: 'deferred serialization itself fails after specialization succeeds'
        deferredIoFail.writeValueAsString(new JacksonIoFailTarget(name: 'boom'))

        then: 'deferred serialize failure propagates instead of falling back'
        def serEx = thrown(SerdeException)
        serEx.message.contains('serialize boom')

        when: 'eager deserialization itself fails after specialization succeeds'
        eagerIoFail.readValue('{"name":"boom"}', JacksonIoFailTarget)

        then: 'eager deserialize failure propagates'
        def eagerDeserEx = thrown(SerdeException)
        eagerDeserEx.message.contains('deserialize boom')

        when: 'deferred deserialization itself fails after specialization succeeds'
        deferredIoFail.readValue('{"name":"boom"}', JacksonIoFailTarget)

        then: 'deferred deserialize failure propagates instead of falling back'
        def deserEx = thrown(SerdeException)
        deserEx.message.contains('deserialize boom')

        cleanup:
        JacksonFallbackWaveState.MAPPER.set(null)
        JacksonFallbackWaveState.LOOKUP_FAIL.set(null)
        JacksonFallbackWaveState.CREATE_SPECIFIC_FAIL.set(null)
        JacksonFallbackWaveState.IO_FAIL.set(null)
        context.close()
    }

    static class JacksonOverrideWaveState {
        static final AtomicReference<JacksonJsonMapper> MAPPER = new AtomicReference<>()
        static final AtomicReference<JsonMapper> SPECIFIC = new AtomicReference<>()
        static final AtomicReference<JsonMapper> SPECIFIC_REGISTRY_ONLY = new AtomicReference<>()
    }

    static class JacksonOverrideTrigger {
        String value
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class JacksonOverrideWaveHolder {
        JacksonOverrideTrigger trigger
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class JacksonOverrideTarget {
        String name
    }

    static class JacksonRegistryOnlyTarget {
        String name
    }

    @Singleton
    @Requires(property = 'spec.name', value = 'jacksonDeferredRegistryOverride')
    static class AmbiguousJacksonRegistryOnlySerdeA implements Serde<JacksonRegistryOnlyTarget> {
        @Override
        void serialize(Encoder encoder, EncoderContext context, Argument<? extends JacksonRegistryOnlyTarget> type, JacksonRegistryOnlyTarget value) throws IOException {
            throw new AssertionError("Should be overridden by mapper registry")
        }

        @Override
        JacksonRegistryOnlyTarget deserialize(Decoder decoder, DecoderContext context, Argument<? super JacksonRegistryOnlyTarget> type) throws IOException {
            throw new AssertionError("Should be overridden by mapper registry")
        }
    }

    @Singleton
    @Requires(property = 'spec.name', value = 'jacksonDeferredRegistryOverride')
    static class AmbiguousJacksonRegistryOnlySerdeB implements Serde<JacksonRegistryOnlyTarget> {
        @Override
        void serialize(Encoder encoder, EncoderContext context, Argument<? extends JacksonRegistryOnlyTarget> type, JacksonRegistryOnlyTarget value) throws IOException {
            throw new AssertionError("Should be overridden by mapper registry")
        }

        @Override
        JacksonRegistryOnlyTarget deserialize(Decoder decoder, DecoderContext context, Argument<? super JacksonRegistryOnlyTarget> type) throws IOException {
            throw new AssertionError("Should be overridden by mapper registry")
        }
    }

    @Singleton
    @Internal
    @Requires(property = 'spec.name', value = 'jacksonDeferredRegistryOverride')
    static class JacksonOverrideTriggerSerde implements Deserializer<JacksonOverrideTrigger> {
        @Override
        Deserializer<JacksonOverrideTrigger> createSpecific(DecoderContext context, Argument<? super JacksonOverrideTrigger> type) {
            def mapper = JacksonOverrideWaveState.MAPPER.get()
            if (mapper != null && JacksonOverrideWaveState.SPECIFIC.get() == null) {
                JacksonOverrideWaveState.SPECIFIC.set(mapper.createSpecific(Argument.of(JacksonOverrideTarget)))
                JacksonOverrideWaveState.SPECIFIC_REGISTRY_ONLY.set(mapper.createSpecific(Argument.of(JacksonRegistryOnlyTarget)))
            }
            return this
        }

        @Override
        JacksonOverrideTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super JacksonOverrideTrigger> type) throws IOException {
            return new JacksonOverrideTrigger(value: decoder.decodeString())
        }
    }

    static class OverridingJacksonRegistry implements SerdeRegistry {
        @Delegate
        final SerdeRegistry delegate
        final AtomicInteger serializerLookups = new AtomicInteger()
        final AtomicInteger deserializerLookups = new AtomicInteger()
        final AtomicInteger registryOnlySerializerLookups = new AtomicInteger()
        final AtomicInteger registryOnlyDeserializerLookups = new AtomicInteger()

        OverridingJacksonRegistry(SerdeRegistry delegate) {
            this.delegate = delegate
        }

        @Override
        <T> Serializer<? super T> findSerializer(Argument<? extends T> forType) throws SerdeException {
            if (forType.type == JacksonOverrideTarget) {
                serializerLookups.incrementAndGet()
                return new Serializer<Object>() {
                    @Override
                    void serialize(Encoder encoder, Serializer.EncoderContext ctx, Argument<?> type, Object value) throws IOException {
                        encoder.encodeString("overridden:${((JacksonOverrideTarget) value).name}")
                    }
                }
            }
            if (forType.type == JacksonRegistryOnlyTarget) {
                registryOnlySerializerLookups.incrementAndGet()
                return new Serializer<Object>() {
                    @Override
                    void serialize(Encoder encoder, Serializer.EncoderContext ctx, Argument<?> type, Object value) throws IOException {
                        encoder.encodeString("registry-only:${((JacksonRegistryOnlyTarget) value).name}")
                    }
                }
            }
            return delegate.findSerializer(forType)
        }

        @Override
        <T> Deserializer<? extends T> findDeserializer(Argument<? extends T> type) throws SerdeException {
            if (type.type == JacksonOverrideTarget) {
                deserializerLookups.incrementAndGet()
                return new UpdatingDeserializer<JacksonOverrideTarget>() {
                    @Override
                    JacksonOverrideTarget deserialize(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super JacksonOverrideTarget> arg) throws IOException {
                        return new JacksonOverrideTarget(name: "overridden-read:${decoder.decodeString()}")
                    }

                    @Override
                    void deserializeInto(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super JacksonOverrideTarget> arg, JacksonOverrideTarget value) throws IOException {
                        value.name = "overridden-update:${decoder.decodeString()}"
                    }
                }
            }
            if (type.type == JacksonRegistryOnlyTarget) {
                registryOnlyDeserializerLookups.incrementAndGet()
                return new UpdatingDeserializer<JacksonRegistryOnlyTarget>() {
                    @Override
                    JacksonRegistryOnlyTarget deserialize(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super JacksonRegistryOnlyTarget> arg) throws IOException {
                        return new JacksonRegistryOnlyTarget(name: "registry-only-read:${decoder.decodeString()}")
                    }

                    @Override
                    void deserializeInto(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super JacksonRegistryOnlyTarget> arg, JacksonRegistryOnlyTarget value) throws IOException {
                        value.name = "registry-only-update:${decoder.decodeString()}"
                    }
                }
            }
            return delegate.findDeserializer(type)
        }
    }

    static class JacksonFallbackWaveState {
        static final AtomicReference<JacksonJsonMapper> MAPPER = new AtomicReference<>()
        static final AtomicReference<JsonMapper> LOOKUP_FAIL = new AtomicReference<>()
        static final AtomicReference<JsonMapper> CREATE_SPECIFIC_FAIL = new AtomicReference<>()
        static final AtomicReference<JsonMapper> IO_FAIL = new AtomicReference<>()
    }

    static class JacksonFallbackTrigger {
        String value
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class JacksonFallbackWaveHolder {
        JacksonFallbackTrigger trigger
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class JacksonFallbackTarget {
        String name
        String secret
    }

    private static Argument<JacksonFallbackTarget> annotatedJacksonFallbackArgument() {
        def metadata = new MutableAnnotationMetadata()
        metadata.addAnnotation(SerdeConfig.SerIgnored.name, [value: ['secret'] as String[]])
        return Argument.of(JacksonFallbackTarget, 'jacksonFallbackTarget', metadata)
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class JacksonCreateSpecificFailTarget {
        String name
    }

    @Serdeable
    @SerdeableGenerated(skip = true)
    static class JacksonIoFailTarget {
        String name
    }

    @Singleton
    @Internal
    @Requires(property = 'spec.name', value = 'jacksonDeferredRegistryFallback')
    static class JacksonFallbackTriggerSerde implements Deserializer<JacksonFallbackTrigger> {
        @Override
        Deserializer<JacksonFallbackTrigger> createSpecific(DecoderContext context, Argument<? super JacksonFallbackTrigger> type) {
            def mapper = JacksonFallbackWaveState.MAPPER.get()
            if (mapper != null && JacksonFallbackWaveState.LOOKUP_FAIL.get() == null) {
                JacksonFallbackWaveState.LOOKUP_FAIL.set(mapper.createSpecific(Argument.of(JacksonFallbackTarget)))
                JacksonFallbackWaveState.CREATE_SPECIFIC_FAIL.set(mapper.createSpecific(Argument.of(JacksonCreateSpecificFailTarget)))
                JacksonFallbackWaveState.IO_FAIL.set(mapper.createSpecific(Argument.of(JacksonIoFailTarget)))
            }
            return this
        }

        @Override
        JacksonFallbackTrigger deserialize(Decoder decoder, DecoderContext context, Argument<? super JacksonFallbackTrigger> type) throws IOException {
            return new JacksonFallbackTrigger(value: decoder.decodeString())
        }
    }

    static class ThrowingJacksonRegistry implements SerdeRegistry {
        @Delegate
        final SerdeRegistry delegate

        ThrowingJacksonRegistry(SerdeRegistry delegate) {
            this.delegate = delegate
        }

        @Override
        <T> Serializer<? super T> findSerializer(Argument<? extends T> forType) throws SerdeException {
            if (forType.type == JacksonFallbackTarget) {
                throw new SerdeException("Simulated registry serializer lookup failure")
            }
            if (forType.type == JacksonCreateSpecificFailTarget) {
                return new Serializer<JacksonCreateSpecificFailTarget>() {
                    @Override
                    Serializer<JacksonCreateSpecificFailTarget> createSpecific(Serializer.EncoderContext ctx, Argument<? extends JacksonCreateSpecificFailTarget> type) throws SerdeException {
                        throw new SerdeException("Simulated registry serializer createSpecific failure")
                    }

                    @Override
                    void serialize(Encoder encoder, Serializer.EncoderContext ctx, Argument<? extends JacksonCreateSpecificFailTarget> type, JacksonCreateSpecificFailTarget value) throws IOException {
                        throw new AssertionError("Should not reach serialize")
                    }
                }
            }
            if (forType.type == JacksonIoFailTarget) {
                return new Serializer<JacksonIoFailTarget>() {
                    @Override
                    void serialize(Encoder encoder, Serializer.EncoderContext ctx, Argument<? extends JacksonIoFailTarget> type, JacksonIoFailTarget value) throws IOException {
                        throw new SerdeException("serialize boom")
                    }
                }
            }
            return delegate.findSerializer(forType)
        }

        @Override
        <T> Deserializer<? extends T> findDeserializer(Argument<? extends T> type) throws SerdeException {
            if (type.type == JacksonFallbackTarget) {
                throw new SerdeException("Simulated registry deserializer lookup failure")
            }
            if (type.type == JacksonCreateSpecificFailTarget) {
                return new Deserializer<JacksonCreateSpecificFailTarget>() {
                    @Override
                    Deserializer<JacksonCreateSpecificFailTarget> createSpecific(Deserializer.DecoderContext ctx, Argument<? super JacksonCreateSpecificFailTarget> arg) throws SerdeException {
                        throw new SerdeException("Simulated registry deserializer createSpecific failure")
                    }

                    @Override
                    JacksonCreateSpecificFailTarget deserialize(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super JacksonCreateSpecificFailTarget> arg) throws IOException {
                        throw new AssertionError("Should not reach deserialize")
                    }
                }
            }
            if (type.type == JacksonIoFailTarget) {
                return new Deserializer<JacksonIoFailTarget>() {
                    @Override
                    JacksonIoFailTarget deserialize(Decoder decoder, Deserializer.DecoderContext ctx, Argument<? super JacksonIoFailTarget> arg) throws IOException {
                        throw new SerdeException("deserialize boom")
                    }
                }
            }
            return delegate.findDeserializer(type)
        }
    }
}
