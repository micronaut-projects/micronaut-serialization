package io.micronaut.serde.jackson.annotation

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.Serializer
import io.micronaut.serde.config.SerializationConfiguration
import io.micronaut.serde.jackson.JsonCompileSpec
import io.micronaut.serde.support.util.JsonNodeEncoder
import io.micronaut.serde.util.BuiltInScalarSerializerLookup
import io.micronaut.serde.util.DocumentContextTracker
import io.micronaut.serde.util.GeneratedSerdeFallbackUtil
import io.micronaut.serde.util.GeneratedSerdeWholeFloatsUtil
import spock.lang.Unroll

/**
 * A serializer that the application registered for a scalar type writes a property of that type, whether the bean has
 * a generated serializer or not. A generated serializer writes a scalar property with the method of the encoder and
 * asks the registry for no serializer, so it leaves such a bean to the runtime serializer.
 *
 * <p>The features are the default ones here. {@code SerdeWholeFloatsAsIntegersSpec} has the same cases with
 * {@code WRITE_WHOLE_FLOATS_AS_INTEGERS}.</p>
 */
class SerdeRegisteredScalarSerializerSpec extends JsonCompileSpec {

    /**
     * Has the runtime serializers write every bean.
     */
    private static final Map<String, Object> RUNTIME = ['micronaut.serde.serialization.disable-generated-serializer': true]

    private static final String IMPORTS = '''
import io.micronaut.context.annotation.Primary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
'''

    private static final String GENERATED = 'test.SerdeTestSerializer'

    private static String textSerializer(String type) {
        """
@Singleton
@Primary
class TextSerializer implements Serializer<$type> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends $type> type, $type value) throws IOException {
        encoder.encodeString("text " + value);
    }
}
"""
    }

    private static String beanSource(String property) {
        """
@Serdeable
class Test {
    private double weight;
    private $property id;

    public double getWeight() {
        return weight;
    }

    public void setWeight(double weight) {
        this.weight = weight;
    }

    public $property getId() {
        return id;
    }

    public void setId($property id) {
        this.id = id;
    }
}
"""
    }

    /**
     * Writes a bean with the generated serializers and with the runtime serializers.
     */
    private List<String> writtenByBoth(String className, String source, Closure<Object> bean) {
        [[:], RUNTIME].collect { Map<String, Object> properties ->
            def context = buildContext(className, source, true, properties)
            try {
                writeJson(jsonMapper, bean(context))
            } finally {
                context.close()
            }
        }
    }

    /**
     * The serializer that writes a bean, which is the generated one or the one it stepped aside for.
     */
    private static String specificSerializer(ApplicationContext context, String className) {
        def type = Argument.of(context.classLoader.loadClass(className))
        def registry = context.getBean(SerdeRegistry)
        def specific = registry.findSerializer(type).createSpecific(registry.newEncoderContext(Object), type)
        (specific.respondsTo('getSerializer') ? specific.getSerializer() : specific).class.name
    }

    @Unroll
    void "a serializer of #type that the application registered writes a #property component of a record"() {
        given: 'a serializer of the application that the registry selects for a scalar type'
        String source = """
package test;
$IMPORTS
@Serdeable
record Test(double weight, $property id) {
}
${textSerializer(type)}
"""
        Closure<Object> bean = { ApplicationContext ctx -> newInstance(ctx, 'test.Test', [900d, value] as Object[]) }

        when:
        def context = buildContext('test.Test', source, true, [:])

        then: 'the generated serializer, which writes the component itself, leaves the record to the runtime serializer'
        specificSerializer(context, 'test.Test') != GENERATED

        and: 'the same is written with the generated serializers on and off'
        writtenByBoth('test.Test', source, bean) == [json, json]

        cleanup:
        context.close()

        where:
        type         | property     | value       | json
        'Boolean'    | 'boolean'    | true        | '{"weight":900.0,"id":"text true"}'
        'Boolean'    | 'Boolean'    | true        | '{"weight":900.0,"id":"text true"}'
        'Byte'       | 'byte'       | 7 as byte   | '{"weight":900.0,"id":"text 7"}'
        'Byte'       | 'Byte'       | 7 as byte   | '{"weight":900.0,"id":"text 7"}'
        'Short'      | 'short'      | 7 as short  | '{"weight":900.0,"id":"text 7"}'
        'Short'      | 'Short'      | 7 as short  | '{"weight":900.0,"id":"text 7"}'
        'Character'  | 'char'       | 'c' as char | '{"weight":900.0,"id":"text c"}'
        'Character'  | 'Character'  | 'c' as char | '{"weight":900.0,"id":"text c"}'
        'Integer'    | 'int'        | 7           | '{"weight":900.0,"id":"text 7"}'
        'Integer'    | 'Integer'    | 7           | '{"weight":900.0,"id":"text 7"}'
        'Long'       | 'long'       | 7L          | '{"weight":900.0,"id":"text 7"}'
        'Long'       | 'Long'       | 7L          | '{"weight":900.0,"id":"text 7"}'
        'Float'      | 'float'      | 7.5f        | '{"weight":900.0,"id":"text 7.5"}'
        'Float'      | 'Float'      | 7.5f        | '{"weight":900.0,"id":"text 7.5"}'
        'Double'     | 'double'     | 7.5d        | '{"weight":"text 900.0","id":"text 7.5"}'
        'Double'     | 'Double'     | 7.5d        | '{"weight":"text 900.0","id":"text 7.5"}'
        'String'     | 'String'     | 'x'         | '{"weight":900.0,"id":"text x"}'
        'BigInteger' | 'BigInteger' | 7G          | '{"weight":900.0,"id":"text 7"}'
        'BigDecimal' | 'BigDecimal' | 7.5G        | '{"weight":900.0,"id":"text 7.5"}'
    }

    @Unroll
    void "a serializer of #type that the application registered writes a #property property of a bean"() {
        given: 'a serializer of the application that the registry selects for a scalar type'
        String source = """
package test;
$IMPORTS
${beanSource(property)}
${textSerializer(type)}
"""
        Closure<Object> bean = { ApplicationContext ctx -> newInstance(ctx, 'test.Test', [weight: 900d, id: value]) }

        when:
        def context = buildContext('test.Test', source, true, [:])

        then: 'the generated serializer, which writes the property itself, leaves the bean to the runtime serializer'
        specificSerializer(context, 'test.Test') != GENERATED

        and: 'the same is written with the generated serializers on and off'
        writtenByBoth('test.Test', source, bean) == [json, json]

        cleanup:
        context.close()

        where:
        type         | property     | value       | json
        'Boolean'    | 'boolean'    | true        | '{"weight":900.0,"id":"text true"}'
        'Byte'       | 'Byte'       | 7 as byte   | '{"weight":900.0,"id":"text 7"}'
        'Short'      | 'short'      | 7 as short  | '{"weight":900.0,"id":"text 7"}'
        'Character'  | 'Character'  | 'c' as char | '{"weight":900.0,"id":"text c"}'
        'Integer'    | 'int'        | 7           | '{"weight":900.0,"id":"text 7"}'
        'Integer'    | 'Integer'    | 7           | '{"weight":900.0,"id":"text 7"}'
        'Long'       | 'Long'       | 7L          | '{"weight":900.0,"id":"text 7"}'
        'Float'      | 'float'      | 7.5f        | '{"weight":900.0,"id":"text 7.5"}'
        'Double'     | 'Double'     | 7.5d        | '{"weight":"text 900.0","id":"text 7.5"}'
        'String'     | 'String'     | 'x'         | '{"weight":900.0,"id":"text x"}'
        'BigInteger' | 'BigInteger' | 7G          | '{"weight":900.0,"id":"text 7"}'
        'BigDecimal' | 'BigDecimal' | 7.5G        | '{"weight":900.0,"id":"text 7.5"}'
    }

    @Unroll
    void "a #kind of every scalar type keeps its generated serializer when the application registered none"() {
        given: 'a property of each type that a generated serializer writes itself, and the serializers of Micronaut Serialization'
        Closure<Object> bean = { ApplicationContext ctx -> instance(ctx) }
        String json = '{"flag":true,"boxedFlag":true,"tiny":1,"boxedTiny":1,"small":2,"boxedSmall":2,' +
            '"letter":99,"boxedLetter":99,"count":3,"boxedCount":3,"total":4,"boxedTotal":4,' +
            '"single":7.5,"boxedSingle":7.5,"weight":900.0,"boxedWeight":900.0,"name":"a","big":5,"exact":6.5}'

        when:
        def context = buildContext('test.Test', source, true, [:])

        then: 'the serializers the registry selects are the built-in ones'
        specificSerializer(context, 'test.Test') == GENERATED

        and:
        writtenByBoth('test.Test', source, bean) == [json, json]

        cleanup:
        context.close()

        where:
        kind     | source                 | instance
        'record' | EVERY_SCALAR_RECORD    | { ApplicationContext ctx -> newInstance(ctx, 'test.Test', EVERY_SCALAR_VALUES.values() as Object[]) }
        'bean'   | EVERY_SCALAR_BEAN      | { ApplicationContext ctx -> newInstance(ctx, 'test.Test', EVERY_SCALAR_VALUES) }
    }

    @Unroll
    void "a serializer of #registered that the application registered leaves a record that writes no #registered to its generated serializer"() {
        given:
        String source = """
package test;
$IMPORTS
@Serdeable
record Test($component) {
}
${textSerializer(registered)}
"""
        Closure<Object> bean = { ApplicationContext ctx -> newInstance(ctx, 'test.Test', [value] as Object[]) }

        when:
        def context = buildContext('test.Test', source, true, [:])

        then: 'only the types that the generated serializer writes itself are asked for'
        specificSerializer(context, 'test.Test') == GENERATED

        and:
        writtenByBoth('test.Test', source, bean) == [json, json]

        cleanup:
        context.close()

        where:
        registered | component           | value | json
        'Integer'  | 'long id'           | 7L    | '{"id":7}'
        'Long'     | 'int id'            | 7     | '{"id":7}'
        'Float'    | 'double id'         | 7.5d  | '{"id":7.5}'
        'String'   | 'int id'            | 7     | '{"id":7}'
        'Integer'  | 'List<Integer> ids' | [7]   | '{"ids":["text 7"]}'
    }

    void "a serializer of a scalar type that the application registered writes the bean that another bean holds"() {
        given:
        String source = """
package test;
$IMPORTS
@Serdeable
record Test(String name, Inner inner, List<Inner> list) {
}

@Serdeable
record Inner(int id) {
}
${textSerializer('Integer')}
"""
        Closure<Object> bean = { ApplicationContext ctx ->
            def inner = newInstance(ctx, 'test.Inner', [7] as Object[])
            newInstance(ctx, 'test.Test', ['a', inner, [inner]] as Object[])
        }
        String json = '{"name":"a","inner":{"id":"text 7"},"list":[{"id":"text 7"}]}'

        when:
        def context = buildContext('test.Test', source, true, [:])

        then: 'the bean that holds no such property keeps its generated serializer and the bean it holds does not'
        specificSerializer(context, 'test.Test') == GENERATED
        specificSerializer(context, 'test.Inner') != 'test.SerdeInnerSerializer'

        and:
        writtenByBoth('test.Test', source, bean) == [json, json]

        cleanup:
        context.close()
    }

    void "a serializer of a scalar type that the application registered writes a record that refers to itself"() {
        given:
        String source = """
package test;
$IMPORTS
import io.micronaut.core.annotation.Nullable;

@Serdeable
record Test(int id, @Nullable Test next) {
}
${textSerializer('Integer')}
"""
        Closure<Object> bean = { ApplicationContext ctx ->
            newInstance(ctx, 'test.Test', [1, newInstance(ctx, 'test.Test', [2, null] as Object[])] as Object[])
        }
        String json = '{"id":"text 1","next":{"id":"text 2"}}'

        expect:
        writtenByBoth('test.Test', source, bean) == [json, json]
    }

    @Unroll
    void "a serializer generated by an earlier version #outcome when the application registered #what"() {
        given: 'a record that writes a String only'
        String source = """
package test;
$IMPORTS
@Serdeable
record Test(String name) {
}
$serializers
"""
        def context = buildContext('test.Test', source, true, [:])
        def type = Argument.of(context.classLoader.loadClass('test.Test'))
        def registry = context.getBean(SerdeRegistry)
        def encoderContext = registry.newEncoderContext(Object)
        def generated = context.classLoader.loadClass(GENERATED).newInstance(encoderContext, type)

        when: 'it is specialized as a serializer generated before 3.3.0 is, which does not say which scalar types it writes'
        def specific = GeneratedSerdeFallbackUtil.withRuntimeObjectFallback(generated, encoderContext, type)

        then:
        specific.is(generated) == keeps

        and: 'asking for the serializers binds no serializer to the document, only a serializer of the application that writes a property does'
        DocumentContextTracker.isDocumentBound(encoderContext) == bound

        when: 'the serializer it answers writes the record'
        def encoder = JsonNodeEncoder.create()
        specific.serialize(encoder, encoderContext, type, newInstance(context, 'test.Test', ['a'] as Object[]))

        then: 'as the runtime serializers do'
        writeJson(jsonMapper, encoder.completedValue) == json
        writtenByBoth('test.Test', source) { ApplicationContext ctx -> newInstance(ctx, 'test.Test', ['a'] as Object[]) } == [json, json]

        cleanup:
        context.close()

        where:
        what                                             | serializers               | keeps | bound | json
        'no serializer'                                  | ''                        | true  | false | '{"name":"a"}'
        'a serializer of String'                         | textSerializer('String')  | false | true  | '{"name":"text a"}'
        'a serializer of Integer'                        | textSerializer('Integer') | false | false | '{"name":"a"}'
        'two serializers of Float and none comes first'  | TWO_FLOAT_SERIALIZERS     | false | false | '{"name":"a"}'
        'a serializer of Float that cannot be created'   | FAILING_FLOAT_SERIALIZER  | false | false | '{"name":"a"}'

        outcome = keeps ? 'writes the bean' : 'leaves the bean to the runtime serializer'
    }

    void "a record with a component of a scalar type whose serializer cannot be created fails as it does with the runtime serializers"() {
        given:
        String source = """
package test;
$IMPORTS
@Serdeable
record Test(String name, float value) {
}
$FAILING_FLOAT_SERIALIZER
"""

        expect: 'the generated serializer leaves the record to the runtime serializer, which reports the serializer'
        [[:], RUNTIME].collect { Map<String, Object> properties ->
            def context = buildContext('test.Test', source, true, properties)
            try {
                writeJson(jsonMapper, newInstance(context, 'test.Test', ['a', 7.5f] as Object[]))
            } catch (Exception e) {
                Throwable root = e
                while (root.cause != null) {
                    root = root.cause
                }
                root.message == 'not created' ? 'not created' : e.toString()
            } finally {
                context.close()
            }
        } == ['not created', 'not created']
    }

    void "a record with a component of a scalar type that has two serializers and none comes first fails as it does with the runtime serializers"() {
        given:
        String source = """
package test;
$IMPORTS
@Serdeable
record Test(String name, float value) {
}
$TWO_FLOAT_SERIALIZERS
"""

        expect: 'the generated serializer leaves the record to the runtime serializer, which reports the two serializers'
        [[:], RUNTIME].collect { Map<String, Object> properties ->
            def context = buildContext('test.Test', source, true, properties)
            try {
                writeJson(jsonMapper, newInstance(context, 'test.Test', ['a', 7.5f] as Object[]))
            } catch (Exception e) {
                Throwable root = e
                while (root.cause != null) {
                    root = root.cause
                }
                root.message.contains('Multiple possible serializers found for type') ? 'two serializers' : e.toString()
            } finally {
                context.close()
            }
        } == ['two serializers', 'two serializers']
    }

    void "a context of the registry answers for the generated serializers and a context of another kind leaves a bean with a scalar property to the runtime serializer"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
record Test(String name, int count) {
}
""", true, [:])
        def lookups = []
        def registry = context.getBean(SerdeRegistry)
        def encoderContext = registry.newEncoderContext(Object)
        def other = Stub(Serializer.EncoderContext) {
            findSerializer(_ as Argument) >> { Argument<?> argument ->
                lookups << argument.type
                registry.findSerializer(argument)
            }
        }

        expect: 'the context of the registry answers from what the registry resolved, for the features of a bean as well'
        encoderContext instanceof BuiltInScalarSerializerLookup
        encoderContext.withFeatures([SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS] as Set, [] as Set) instanceof BuiltInScalarSerializerLookup
        GeneratedSerdeWholeFloatsUtil.hasBuiltInSerializers(encoderContext, GeneratedSerdeWholeFloatsUtil.EVERY_SCALAR)

        and: 'a context of another kind, which may select a serializer by more than the type, is asked for nothing and keeps only a serializer that writes no scalar type'
        !GeneratedSerdeWholeFloatsUtil.hasBuiltInSerializers(other, GeneratedSerdeWholeFloatsUtil.STRING | GeneratedSerdeWholeFloatsUtil.INT)
        GeneratedSerdeWholeFloatsUtil.hasBuiltInSerializers(other, 0)
        lookups == []

        cleanup:
        context.close()
    }

    void "a context that selects a serializer by the name of a property has the runtime serializer write the bean, as it would without the generated serializers"() {
        given: 'a record that writes a String, and a context that selects a serializer of its own for the property name only'
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
record Test(String name, String title) {
}
""", true, [:])
        def type = Argument.of(context.classLoader.loadClass('test.Test'))
        def registry = context.getBean(SerdeRegistry)
        def encoderContext = new NameSensitiveContext(registry.newEncoderContext(Object))
        def generated = context.classLoader.loadClass(GENERATED).newInstance(encoderContext, type)

        expect: 'the serializer of String it resolves by the type alone is the built-in one'
        encoderContext.findSerializer(Argument.STRING) instanceof io.micronaut.serde.util.BuiltInScalarSerializer

        when:
        def specific = GeneratedSerdeFallbackUtil.withRuntimeObjectFallback(generated, encoderContext, type)
        def encoder = JsonNodeEncoder.create()
        specific.serialize(encoder, encoderContext, type, newInstance(context, 'test.Test', ['a', 'b'] as Object[]))

        then: 'the runtime serializer asks the context for the serializer of each property, by its name too'
        !specific.is(generated)
        writeJson(jsonMapper, encoder.completedValue) == '{"name":"text a","title":"b"}'

        cleanup:
        context.close()
    }

    void "a registry that replaces the default one and answers a serializer of its own for #selects writes the same with the generated serializers on and off"() {
        given: 'a registry that extends the default one and selects a serializer of String that is no bean'
        String source = """
package test;
$IMPORTS
import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.DefaultSerdeRegistry;

@Serdeable
record Test(String name, int count) {
}

@Singleton
@Replaces(DefaultSerdeRegistry.class)
class TextRegistry extends DefaultSerdeRegistry {
    private static final Serializer<String> TEXT = new Serializer<>() {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends String> type, String value) throws IOException {
            encoder.encodeString("text " + value);
        }
    };

    TextRegistry(BeanContext beanContext,
                 SerdeIntrospections introspections,
                 ConversionService conversionService,
                 SerdeConfiguration serdeConfiguration,
                 SerializationConfiguration serializationConfiguration,
                 DeserializationConfiguration deserializationConfiguration) {
        super(beanContext, introspections, conversionService, serdeConfiguration, serializationConfiguration, deserializationConfiguration);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> Serializer<? super T> findSerializer(Argument<? extends T> type) throws SerdeException {
        if (type.getType() == String.class && $selected) {
            return (Serializer<? super T>) TEXT;
        }
        return super.findSerializer(type);
    }
}
"""
        Closure<Object> bean = { ApplicationContext ctx -> newInstance(ctx, 'test.Test', ['a', 7] as Object[]) }
        String json = '{"name":"text a","count":7}'

        when:
        def context = buildContext('test.Test', source, true, [:])

        then: 'the registry is the one of the application'
        context.getBean(SerdeRegistry).class.name == 'test.TextRegistry'

        and: 'the generated serializer, which writes a String itself, leaves the record to the runtime serializer'
        specificSerializer(context, 'test.Test') != GENERATED

        and:
        writtenByBoth('test.Test', source, bean) == [json, json]

        cleanup:
        context.close()

        where: 'the registry is asked for the serializer of a property with the argument of the property'
        selects                     | selected
        'a scalar type'             | 'true'
        'a property of scalar type' | 'type.getName().equals("name")'
    }

    private static final String FAILING_FLOAT_SERIALIZER = '''
@Singleton
@Primary
class FailingSerializer implements Serializer<Float> {
    FailingSerializer() {
        throw new IllegalStateException("not created");
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Float> type, Float value) throws IOException {
        encoder.encodeString("failing " + value);
    }
}
'''

    private static final String TWO_FLOAT_SERIALIZERS = '''
@Singleton
class FirstSerializer implements Serializer<Float> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Float> type, Float value) throws IOException {
        encoder.encodeString("first " + value);
    }
}

@Singleton
class SecondSerializer implements Serializer<Float> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Float> type, Float value) throws IOException {
        encoder.encodeString("second " + value);
    }
}
'''

    private static final Map<String, Object> EVERY_SCALAR_VALUES = [
        flag: true, boxedFlag: true, tiny: 1 as byte, boxedTiny: 1 as byte, small: 2 as short, boxedSmall: 2 as short,
        letter: 'c' as char, boxedLetter: 'c' as char, count: 3, boxedCount: 3, total: 4L, boxedTotal: 4L,
        single: 7.5f, boxedSingle: 7.5f, weight: 900d, boxedWeight: 900d,
        name: 'a', big: 5G, exact: 6.5G
    ]

    private static final Map<String, String> EVERY_SCALAR_TYPES = [
        flag: 'boolean', boxedFlag: 'Boolean', tiny: 'byte', boxedTiny: 'Byte', small: 'short', boxedSmall: 'Short',
        letter: 'char', boxedLetter: 'Character', count: 'int', boxedCount: 'Integer', total: 'long', boxedTotal: 'Long',
        single: 'float', boxedSingle: 'Float', weight: 'double', boxedWeight: 'Double',
        name: 'String', big: 'BigInteger', exact: 'BigDecimal'
    ]

    private static final String EVERY_SCALAR_RECORD = """
package test;
$IMPORTS
@Serdeable
record Test(${EVERY_SCALAR_TYPES.collect { name, type -> "$type $name" }.join(', ')}) {
}
"""

    private static final String EVERY_SCALAR_BEAN = """
package test;
$IMPORTS
@Serdeable
class Test {
${EVERY_SCALAR_TYPES.collect { name, type -> accessors(type, name) }.join('\n')}
}
"""

    private static String accessors(String type, String name) {
        """
    private $type $name;

    public $type get${name.capitalize()}() {
        return $name;
    }

    public void set${name.capitalize()}($type $name) {
        this.$name = $name;
    }
"""
    }

    /**
     * A context of no registry, which selects a serializer of its own for a String property named name.
     */
    static class NameSensitiveContext implements Serializer.EncoderContext {

        @groovy.lang.Delegate(interfaces = false)
        final Serializer.EncoderContext delegate

        NameSensitiveContext(Serializer.EncoderContext delegate) {
            this.delegate = delegate
        }

        @Override
        <T, D extends Serializer<? extends T>> D findSerializer(Argument<? extends T> forType) throws io.micronaut.serde.exceptions.SerdeException {
            if (forType.type == String && forType.name == 'name') {
                return (D) new Serializer<String>() {
                    @Override
                    void serialize(io.micronaut.serde.Encoder encoder, Serializer.EncoderContext ctx, Argument<? extends String> t, String value) throws IOException {
                        encoder.encodeString('text ' + value)
                    }
                }
            }
            return delegate.findSerializer(forType)
        }

        @Override
        Serializer.EncoderContext withFeatures(Set<SerializationConfiguration.Feature> includedFeatures,
                                               Set<SerializationConfiguration.Feature> excludedFeatures) {
            // stays the context that selects the serializers, for the features of a bean as well
            if (includedFeatures.isEmpty() && excludedFeatures.isEmpty()) {
                return this
            }
            return new NameSensitiveContext(delegate.withFeatures(includedFeatures, excludedFeatures))
        }
    }
}
