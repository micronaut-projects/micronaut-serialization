package io.micronaut.serde.jackson.annotation

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.serde.Encoder
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.config.SerializationConfiguration
import io.micronaut.serde.jackson.JsonCompileSpec
import io.micronaut.serde.jackson.features.WholeFloatsBean
import io.micronaut.serde.support.util.JsonNodeEncoder
import io.micronaut.serde.util.GeneratedSerdeWholeFloatsUtil
import spock.lang.Unroll

/**
 * {@code SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS}.
 *
 * <p>A property asks for it with {@code @JsonFormat(shape = NUMBER_INT)} and refuses it with
 * {@code shape = NUMBER_FLOAT}. {@code JsonFormat.Feature} of Jackson has no constant for the feature itself, so the
 * tests set it on a bean and on a property with {@code io.micronaut.serde.jackson.features.Features}, which is mapped
 * to the members of {@code SerdeConfig} that {@code @JsonFormat(with = …, without = …)} is mapped to.</p>
 */
class SerdeWholeFloatsAsIntegersSpec extends JsonCompileSpec {

    private static final Map<String, Object> ON = ['micronaut.serde.serialization.write-whole-floats-as-integers': true]

    /**
     * Has the runtime serializers write every bean, as a generated serializer steps aside for this feature.
     */
    private static final Map<String, Object> RUNTIME = ['micronaut.serde.serialization.disable-generated-serializer': true]

    private static final String WITH_FEATURE = '@Features(with = "WRITE_WHOLE_FLOATS_AS_INTEGERS")'
    private static final String WITHOUT_FEATURE = '@Features(without = "WRITE_WHOLE_FLOATS_AS_INTEGERS")'
    private static final String NUMBER_INT = '@JsonFormat(shape = JsonFormat.Shape.NUMBER_INT)'
    private static final String NUMBER_FLOAT = '@JsonFormat(shape = JsonFormat.Shape.NUMBER_FLOAT)'

    private static final String IMPORTS = '''
import com.fasterxml.jackson.annotation.JsonFormat;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.serde.jackson.features.Features;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
'''

    private static final String WHOLE = '{"primitive":900,"boxed":900,"single":900,"boxedSingle":900,' +
        '"array":[900,0.5],"singles":[900,0.5],"list":[900,0.5],"map":{"a":900,"b":0.5},"optional":900,' +
        '"maybe":900,"number":900,"any":900,"anyList":[900,"a"],"anyMap":{"a":900}}'

    private static final String FRACTIONS = '{"primitive":900.0,"boxed":900.0,"single":900.0,"boxedSingle":900.0,' +
        '"array":[900.0,0.5],"singles":[900.0,0.5],"list":[900.0,0.5],"map":{"a":900.0,"b":0.5},"optional":900.0,' +
        '"maybe":900.0,"number":900.0,"any":900.0,"anyList":[900.0,"a"],"anyMap":{"a":900.0}}'

    private static String numbersSource(String typeAnnotation) {
        """
package test;
$IMPORTS
@Serdeable
$typeAnnotation
record Numbers(double primitive, Double boxed, float single, Float boxedSingle,
               double[] array, float[] singles, List<Double> list, Map<String, Double> map,
               OptionalDouble optional, Optional<Double> maybe, Number number,
               Object any, List<Object> anyList, Map<String, Object> anyMap) {
}
"""
    }

    /**
     * Writes a bean with the generated serializers and with the runtime serializers.
     */
    private List<String> writtenByBoth(String className, String source, Map<String, Object> configuration, Closure<Object> bean) {
        [configuration, configuration + RUNTIME].collect { Map<String, Object> properties ->
            def context = buildContext(className, source, true, properties)
            try {
                writeJson(jsonMapper, bean(context))
            } finally {
                context.close()
            }
        }
    }

    private Object numbers(ApplicationContext context) {
        newInstance(context, 'test.Numbers', [
            900d, 900d, 900f, 900f,
            [900d, 0.5d] as double[], [900f, 0.5f] as float[], [900d, 0.5d], [a: 900d, b: 0.5d],
            OptionalDouble.of(900d), Optional.of(900d), 900d,
            900d, [900d, 'a'], [a: 900d]
        ] as Object[])
    }

    void "a whole floating-point value is written with a fraction when the feature is off"() {
        given:
        def context = buildContext('test.Numbers', numbersSource(''), true, [:])
        def configuration = context.getBean(SerializationConfiguration)

        expect:
        !configuration.writeWholeFloatsAsIntegers()
        !configuration.features().contains(SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS)
        !SerializationConfiguration.DEFAULT_FEATURES.contains(SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS)
        writeJson(jsonMapper, numbers(context)) == FRACTIONS
        writtenByBoth('test.Numbers', numbersSource(''), [:]) { numbers(it) } == [FRACTIONS, FRACTIONS]

        cleanup:
        context.close()
    }

    void "a whole floating-point value is written as an integer when the feature is on by configuration"() {
        given:
        def context = buildContext('test.Numbers', numbersSource(''), true, ON)
        def configuration = context.getBean(SerializationConfiguration)

        expect:
        configuration.writeWholeFloatsAsIntegers()
        configuration.features().contains(SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS)
        writeJson(jsonMapper, numbers(context)) == WHOLE
        writtenByBoth('test.Numbers', numbersSource(''), ON) { numbers(it) } == [WHOLE, WHOLE]

        cleanup:
        context.close()
    }

    void "a whole floating-point value is written as an integer when the feature is on for the bean"() {
        given:
        def context = buildContext('test.Numbers', numbersSource(WITH_FEATURE), true, [:])

        expect:
        writeJson(jsonMapper, numbers(context)) == WHOLE
        writtenByBoth('test.Numbers', numbersSource(WITH_FEATURE), [:]) { numbers(it) } == [WHOLE, WHOLE]

        cleanup:
        context.close()
    }

    void "the feature of a property applies to that property alone"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
record Test($WITH_FEATURE double with, double without,
            $WITH_FEATURE Double boxedWith, Double boxedWithout,
            $WITH_FEATURE float singleWith, float singleWithout,
            $WITH_FEATURE double[] arrayWith, double[] arrayWithout,
            $WITH_FEATURE float[] singlesWith, float[] singlesWithout,
            $WITH_FEATURE List<Double> listWith, List<Double> listWithout,
            $WITH_FEATURE Map<String, Double> mapWith, Map<String, Double> mapWithout,
            $WITH_FEATURE OptionalDouble optionalWith, OptionalDouble optionalWithout,
            $WITH_FEATURE Optional<Double> maybeWith, Optional<Double> maybeWithout,
            $WITH_FEATURE Number numberWith, Number numberWithout,
            $WITH_FEATURE Object anyWith, Object anyWithout,
            $WITH_FEATURE List<Object> anyListWith, List<Object> anyListWithout) {
}
""", true, [:])
        def bean = newInstance(context, 'test.Test', [
            900d, 900d, 900d, 900d, 900f, 900f,
            [900d] as double[], [900d] as double[], [900f] as float[], [900f] as float[],
            [900d], [900d], [a: 900d], [a: 900d],
            OptionalDouble.of(900d), OptionalDouble.of(900d), Optional.of(900d), Optional.of(900d),
            900d, 900d, 900d, 900d, [900d], [900d]
        ] as Object[])

        expect:
        writeJson(jsonMapper, bean) == '{"with":900,"without":900.0,"boxedWith":900,"boxedWithout":900.0,' +
            '"singleWith":900,"singleWithout":900.0,"arrayWith":[900],"arrayWithout":[900.0],' +
            '"singlesWith":[900],"singlesWithout":[900.0],"listWith":[900],"listWithout":[900.0],' +
            '"mapWith":{"a":900},"mapWithout":{"a":900.0},"optionalWith":900,"optionalWithout":900.0,' +
            '"maybeWith":900,"maybeWithout":900.0,"numberWith":900,"numberWithout":900.0,' +
            '"anyWith":900,"anyWithout":900.0,"anyListWith":[900],"anyListWithout":[900.0]}'

        cleanup:
        context.close()
    }

    @Unroll
    void "a property switches the feature off for itself when the feature is on #where"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
$typeAnnotation
record Test(double on, $WITHOUT_FEATURE double off,
            List<Double> listOn, $WITHOUT_FEATURE List<Double> listOff,
            double[] arrayOn, $WITHOUT_FEATURE double[] arrayOff,
            OptionalDouble optionalOn, $WITHOUT_FEATURE OptionalDouble optionalOff,
            Number numberOn, $WITHOUT_FEATURE Number numberOff,
            Object anyOn, $WITHOUT_FEATURE Object anyOff) {
}
""", true, configuration)
        def bean = newInstance(context, 'test.Test', [
            900d, 900d, [900d], [900d], [900d] as double[], [900d] as double[],
            OptionalDouble.of(900d), OptionalDouble.of(900d), 900d, 900d, 900d, 900d
        ] as Object[])

        expect:
        writeJson(jsonMapper, bean) == '{"on":900,"off":900.0,"listOn":[900],"listOff":[900.0],' +
            '"arrayOn":[900],"arrayOff":[900.0],"optionalOn":900,"optionalOff":900.0,' +
            '"numberOn":900,"numberOff":900.0,"anyOn":900,"anyOff":900.0}'

        cleanup:
        context.close()

        where:
        where              | typeAnnotation | configuration
        'for the bean'     | WITH_FEATURE   | [:]
        'by configuration' | ''             | ON
    }

    @Unroll
    void "the double #value is written as #expected"() {
        given:
        String source = """
package test;
$IMPORTS
@Serdeable
record Test(double primitive, Double boxed, double[] array, OptionalDouble optional, Number number, Object any) {
}
"""
        double d = value
        String json = '{"primitive":' + expected + ',"boxed":' + expected + ',"array":[' + expected +
            '],"optional":' + expected + ',"number":' + expected + ',"any":' + expected + '}'

        expect:
        writtenByBoth('test.Test', source, ON) {
            newInstance(it, 'test.Test', [d, d, [d] as double[], OptionalDouble.of(d), d, d] as Object[])
        } == [json, json]

        where:
        value                    | expected
        900d                     | '900'
        -900d                    | '-900'
        0d                       | '0'
        -0d                      | '0'
        0.5d                     | '0.5'
        -1.5d                    | '-1.5'
        900.0000001d             | '900.0000001'
        9007199254740992d        | '9007199254740992'      // 2^53
        -9007199254740992d       | '-9007199254740992'
        9007199254740994d        | '9.007199254740994E15'  // the next double after 2^53
        -9007199254740994d       | '-9.007199254740994E15'
        1.0E20d                  | '1.0E20'
        Double.MAX_VALUE         | '1.7976931348623157E308'
        Double.MIN_VALUE         | '4.9E-324'
        Double.NaN               | '"NaN"'
        Double.POSITIVE_INFINITY | '"Infinity"'
        Double.NEGATIVE_INFINITY | '"-Infinity"'
    }

    @Unroll
    void "the float #value is written as #expected"() {
        given:
        String source = """
package test;
$IMPORTS
@Serdeable
record Test(float primitive, Float boxed, float[] array, Number number, Object any) {
}
"""
        float f = value
        String json = '{"primitive":' + expected + ',"boxed":' + expected + ',"array":[' + expected +
            '],"number":' + expected + ',"any":' + expected + '}'

        expect:
        writtenByBoth('test.Test', source, ON) {
            newInstance(it, 'test.Test', [f, f, [f] as float[], f, f] as Object[])
        } == [json, json]

        where:
        value                   | expected
        900f                    | '900'
        -0f                     | '0'
        0.5f                    | '0.5'
        16777216f               | '16777216'              // 2^24, the last whole number before a float skips one
        9007199254740992f       | '9007199254740992'      // 2^53
        18014398509481984f      | '1.8014399E16'          // 2^54
        1.0E20f                 | '1.0E20'
        Float.NaN               | '"NaN"'
        Float.POSITIVE_INFINITY | '"Infinity"'
    }

    void "the shape NUMBER_INT of a property writes its whole values as integers when the feature is off"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
record Test($NUMBER_INT double shaped, double plain,
            $NUMBER_INT Double boxedShaped, Double boxedPlain,
            $NUMBER_INT float singleShaped, float singlePlain,
            $NUMBER_INT double fraction,
            $NUMBER_INT double[] arrayShaped, double[] arrayPlain,
            $NUMBER_INT float[] singlesShaped,
            $NUMBER_INT List<Double> listShaped, List<Double> listPlain,
            $NUMBER_INT Map<String, Double> mapShaped, Map<String, Double> mapPlain,
            $NUMBER_INT OptionalDouble optionalShaped, OptionalDouble optionalPlain,
            $NUMBER_INT Number numberShaped, Number numberPlain,
            $NUMBER_INT Object anyShaped, Object anyPlain,
            $NUMBER_INT int integer) {
}
""", true, [:])
        def bean = newInstance(context, 'test.Test', [
            900d, 900d, 900d, 900d, 900f, 900f, 0.5d,
            [900d, 0.5d] as double[], [900d] as double[], [900f] as float[],
            [900d, 0.5d], [900d], [a: 900d], [a: 900d],
            OptionalDouble.of(900d), OptionalDouble.of(900d), 900d, 900d, 900d, 900d, 900
        ] as Object[])

        expect:
        writeJson(jsonMapper, bean) == '{"shaped":900,"plain":900.0,"boxedShaped":900,"boxedPlain":900.0,' +
            '"singleShaped":900,"singlePlain":900.0,"fraction":0.5,' +
            '"arrayShaped":[900,0.5],"arrayPlain":[900.0],"singlesShaped":[900],' +
            '"listShaped":[900,0.5],"listPlain":[900.0],"mapShaped":{"a":900},"mapPlain":{"a":900.0},' +
            '"optionalShaped":900,"optionalPlain":900.0,"numberShaped":900,"numberPlain":900.0,' +
            '"anyShaped":900,"anyPlain":900.0,"integer":900}'

        and: 'what is written is read back'
        jsonMapper.readValue(writeJson(jsonMapper, bean), argumentOf(context, 'test.Test')).shaped == 900d

        cleanup:
        context.close()
    }

    @Unroll
    void "the shape NUMBER_FLOAT of a property keeps the fraction when the feature is on #where"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
$typeAnnotation
record Test($NUMBER_FLOAT double shaped, double plain,
            $NUMBER_FLOAT Double boxedShaped, Double boxedPlain,
            $NUMBER_FLOAT float singleShaped,
            $NUMBER_FLOAT double[] arrayShaped, double[] arrayPlain,
            $NUMBER_FLOAT List<Double> listShaped, List<Double> listPlain,
            $NUMBER_FLOAT Map<String, Double> mapShaped,
            $NUMBER_FLOAT OptionalDouble optionalShaped,
            $NUMBER_FLOAT Number numberShaped,
            $NUMBER_FLOAT Object anyShaped, Object anyPlain) {
}
""", true, configuration)
        def bean = newInstance(context, 'test.Test', [
            900d, 900d, 900d, 900d, 900f,
            [900d] as double[], [900d] as double[], [900d], [900d], [a: 900d],
            OptionalDouble.of(900d), 900d, 900d, 900d
        ] as Object[])

        expect:
        writeJson(jsonMapper, bean) == '{"shaped":900.0,"plain":900,"boxedShaped":900.0,"boxedPlain":900,' +
            '"singleShaped":900.0,"arrayShaped":[900.0],"arrayPlain":[900],' +
            '"listShaped":[900.0],"listPlain":[900],"mapShaped":{"a":900.0},' +
            '"optionalShaped":900.0,"numberShaped":900.0,"anyShaped":900.0,"anyPlain":900}'

        cleanup:
        context.close()

        where:
        where              | typeAnnotation | configuration
        'for the bean'     | WITH_FEATURE   | [:]
        'by configuration' | ''             | ON
    }

    void "a pattern or a string shape wins over the feature"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
record Test(@JsonFormat(pattern = "0.00") double pattern,
            @JsonFormat(shape = JsonFormat.Shape.STRING) double string,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Float boxedString,
            @JsonFormat(shape = JsonFormat.Shape.NUMBER) double number,
            @JsonFormat(shape = JsonFormat.Shape.NUMBER) Float boxedNumber,
            BigDecimal decimal, int integer, long big) {
}
""", true, ON)
        def bean = newInstance(context, 'test.Test', [900d, 900d, 900f, 900d, 900f, new BigDecimal('900.0'), 900, 900L] as Object[])

        expect:
        writeJson(jsonMapper, bean) == '{"pattern":"900.00","string":"900.0","boxedString":"900.0",' +
            '"number":900,"boxedNumber":900,"decimal":900.0,"integer":900,"big":900}'

        cleanup:
        context.close()
    }

    void "what the feature writes is read back"() {
        given:
        def context = buildContext('test.Numbers', numbersSource(''), true, ON)
        def written = numbers(context)

        when:
        String json = writeJson(jsonMapper, written)
        def read = jsonMapper.readValue(json, argumentOf(context, 'test.Numbers'))

        then:
        json == WHOLE
        read.primitive == 900d
        read.boxed == 900d
        read.single == 900f
        read.boxedSingle == 900f
        read.array == [900d, 0.5d] as double[]
        read.singles == [900f, 0.5f] as float[]
        read.list == [900d, 0.5d]
        read.list[0] instanceof Double
        read.map == [a: 900d, b: 0.5d]
        read.map.a instanceof Double
        read.optional == OptionalDouble.of(900d)
        read.maybe == Optional.of(900d)
        read.number == 900

        cleanup:
        context.close()
    }

    void "a value that is not the property of a bean is written with the feature of the configuration"() {
        given:
        def context = buildContext('test.Numbers', numbersSource(''), true, ON)

        expect:
        writeJson(jsonMapper, 900d) == '900'
        writeJson(jsonMapper, 900f) == '900'
        writeJson(jsonMapper, [900d, 0.5d]) == '[900,0.5]'
        writeJson(jsonMapper, [a: 900d]) == '{"a":900}'
        writeJson(jsonMapper, [900d] as double[]) == '[900]'
        writeJson(jsonMapper, [900f] as float[]) == '[900]'
        writeJson(jsonMapper, OptionalDouble.of(900d)) == '900'

        cleanup:
        context.close()
    }

    void "a floating-point key of a map is written as the value is, and negative zero keeps its spelling"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
record Test(Map<Double, String> keys, Map<Float, String> singles, $WITHOUT_FEATURE Map<Double, String> fractions) {
}
""", true, ON)
        def bean = newInstance(context, 'test.Test', [
            [(900d): 'a', (0.5d): 'b', (0d): 'zero', (-0d): 'negative zero'],
            [(900f): 'a', (0f): 'zero', (-0f): 'negative zero'],
            [(900d): 'a']
        ] as Object[])

        when:
        String json = writeJson(jsonMapper, bean)
        def read = jsonMapper.readValue(json, argumentOf(context, 'test.Test'))

        then: 'a map holds 0.0 and -0.0 as two keys, which stay two keys'
        json == '{"keys":{"900":"a","0.5":"b","0":"zero","-0.0":"negative zero"},' +
            '"singles":{"900":"a","0":"zero","-0.0":"negative zero"},"fractions":{"900.0":"a"}}'
        read == bean
        read.keys.size() == 4
        read.singles.size() == 3

        cleanup:
        context.close()
    }

    void "a generated serializer writes the feature of the configuration itself"() {
        given:
        String source = """
package test;
$IMPORTS
@Serdeable
record Test(String name, double value, Double boxed, float single, Float boxedSingle, List<Double> list) {
}
"""
        Object[] values = ['a', 900d, 900d, 900f, 900f, [900d]]

        when: 'the feature is off'
        def context = buildContext('test.Test', source, true, [:])

        then: 'the generated serializer writes the bean'
        specificSerializer(context, 'test.Test').class.name == 'test.SerdeTestSerializer'
        writeJson(jsonMapper, newInstance(context, 'test.Test', values)) ==
            '{"name":"a","value":900.0,"boxed":900.0,"single":900.0,"boxedSingle":900.0,"list":[900.0]}'

        when: 'the feature is on'
        context.close()
        context = buildContext('test.Test', source, true, ON)

        then: 'the generated serializer writes the bean as well'
        specificSerializer(context, 'test.Test').class.name == 'test.SerdeTestSerializer'
        writeJson(jsonMapper, newInstance(context, 'test.Test', values)) ==
            '{"name":"a","value":900,"boxed":900,"single":900,"boxedSingle":900,"list":[900]}'

        and: 'it keeps what the context says in a field'
        readsFeatureFromContext(context, 'test.SerdeTestSerializer')

        cleanup:
        context.close()
    }

    void "a generated serializer reads the feature once, when it is created"() {
        given:
        def context = ApplicationContext.run(ON)
        def mapper = context.getBean(io.micronaut.json.JsonMapper)
        String generated = generatedTestSource('io.micronaut.serde.jackson.features.SerdeWholeFloatsBeanSerializer')
        // An object and the elements of a list are written by code of their own
        String[] writers = generated.split('public void serializeElements\\(')

        expect:
        writeJson(mapper, new WholeFloatsBean('a', 900d, 900d, 900f, 900f, [900d])) ==
            '{"name":"a","value":900,"boxed":900,"single":900,"boxedSingle":900,"list":[900]}'
        generated.contains('private final boolean wholeFloats;')
        generated.count('GeneratedSerdeWholeFloatsUtil.enabled(') == 1
        generated.contains('this.wholeFloats = GeneratedSerdeWholeFloatsUtil.enabled(context);')
        writers.length == 2
        writers.every {
            it.count('if (this.wholeFloats) {') == 4 &&
                it.count('GeneratedSerdeWholeFloatsUtil.encodeDouble(encoder, ') == 2 &&
                it.count('GeneratedSerdeWholeFloatsUtil.encodeFloat(encoder, ') == 2 &&
                it.count('encoder.encodeDouble(') == 2 &&
                it.count('encoder.encodeFloat(') == 2
        }
        // The bean does not set the feature, and the serializer writes a String, two doubles and two floats itself
        generated.contains('GeneratedSerdeFallbackUtil.withWholeFloatsRuntimeObjectFallback(this, context, type, false, ' +
            (GeneratedSerdeWholeFloatsUtil.STRING | GeneratedSerdeWholeFloatsUtil.DOUBLE | GeneratedSerdeWholeFloatsUtil.FLOAT) + ')')

        cleanup:
        context.close()
    }

    void "a generated serializer of a bean without a floating-point property does not read the feature"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
record Test(String name, int value, List<Double> list) {
}
""", true, ON)

        expect:
        specificSerializer(context, 'test.Test').class.name == 'test.SerdeTestSerializer'
        writeJson(jsonMapper, newInstance(context, 'test.Test', ['a', 900, [900d]] as Object[])) == '{"name":"a","value":900,"list":[900]}'
        !readsFeatureFromContext(context, 'test.SerdeTestSerializer')

        cleanup:
        context.close()
    }

    @Unroll
    void "a bean that #sets the feature has a generated serializer that writes #expected when the feature is #feature"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
$typeAnnotation
record Test(String name, double value, Float boxed, List<Double> list, Held held) {
}

@Serdeable
record Held(double value) {
}
""", true, configuration)
        def bean = newInstance(context, 'test.Test', ['a', 900d, 900f, [900d], newInstance(context, 'test.Held', [900d] as Object[])] as Object[])

        expect: 'the generated serializer writes the bean, and what the bean holds, as the bean says'
        specificSerializer(context, 'test.Test').class.name == 'test.SerdeTestSerializer'
        writeJson(jsonMapper, bean) == '{"name":"a","value":' + expected + ',"boxed":' + expected +
            ',"list":[' + expected + '],"held":{"value":' + expected + '}}'

        and: 'the feature is decided in the generated source, not read from the context'
        !readsFeatureFromContext(context, 'test.SerdeTestSerializer')

        cleanup:
        context.close()

        where:
        sets       | typeAnnotation  | configuration | expected
        'enables'  | WITH_FEATURE    | [:]           | '900'
        'enables'  | WITH_FEATURE    | ON            | '900'
        'disables' | WITHOUT_FEATURE | ON            | '900.0'
        'disables' | WITHOUT_FEATURE | [:]           | '900.0'

        feature = configuration ? 'on' : 'off'
    }

    @Unroll
    void "the generated serializer of a class writes #expected when #where"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
$typeAnnotation
class Test {
    private double value;
    private Double boxed;
    private float single;
    private Float boxedSingle;
    private List<Double> list;
    private Held held;

    public double getValue() { return value; }
    public void setValue(double value) { this.value = value; }
    public Double getBoxed() { return boxed; }
    public void setBoxed(Double boxed) { this.boxed = boxed; }
    public float getSingle() { return single; }
    public void setSingle(float single) { this.single = single; }
    public Float getBoxedSingle() { return boxedSingle; }
    public void setBoxedSingle(Float boxedSingle) { this.boxedSingle = boxedSingle; }
    public List<Double> getList() { return list; }
    public void setList(List<Double> list) { this.list = list; }
    public Held getHeld() { return held; }
    public void setHeld(Held held) { this.held = held; }
}

@Serdeable
class Held {
    private double value;

    public double getValue() { return value; }
    public void setValue(double value) { this.value = value; }
}
""", true, configuration)
        def bean = newInstance(context, 'test.Test', [
            value: 900d, boxed: 900d, single: 900f, boxedSingle: 900f, list: [900d], held: newInstance(context, 'test.Held', [value: 900d])
        ])

        expect:
        specificSerializer(context, 'test.Test').class.name == 'test.SerdeTestSerializer'
        writeJson(jsonMapper, bean) == '{"value":' + expected + ',"boxed":' + expected + ',"single":' + expected +
            ',"boxedSingle":' + expected + ',"list":[' + expected + '],"held":{"value":' + expected + '}}'
        readsFeatureFromContext(context, 'test.SerdeTestSerializer') == !typeAnnotation

        cleanup:
        context.close()

        where:
        where                                  | typeAnnotation  | configuration | expected
        'the feature is off'                   | ''              | [:]           | '900.0'
        'the feature is on by configuration'   | ''              | ON            | '900'
        'the class enables the feature'        | WITH_FEATURE    | [:]           | '900'
        'the class disables the feature'       | WITHOUT_FEATURE | ON            | '900.0'
    }

    @Unroll
    void "a serializer of #type that the application registered writes the property when #where"() {
        given: 'a serializer of the application that the registry selects for the floating-point type'
        String source = """
package test;
$IMPORTS
import io.micronaut.context.annotation.Primary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import jakarta.inject.Singleton;
import java.io.IOException;

@Serdeable
$typeAnnotation
record Test(String name, $primitive value, $type boxed, int count) {
}

@Singleton
@Primary
class TextSerializer implements Serializer<$type> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends $type> type, $type value) throws IOException {
        encoder.encodeString("text " + value);
    }
}
"""
        Closure<Object> bean = { ApplicationContext context ->
            newInstance(context, 'test.Test', ['a', number, number, 900] as Object[])
        }
        String json = '{"name":"a","value":"text 900.0","boxed":"text 900.0","count":900}'

        expect: 'the same with the generated serializers on and off'
        writtenByBoth('test.Test', source, configuration, bean) == [json, json]

        where:
        type     | primitive | number | typeAnnotation  | configuration | where
        'Double' | 'double'  | 900d   | ''              | ON            | 'the feature is on by configuration'
        'Double' | 'double'  | 900d   | WITH_FEATURE    | [:]           | 'the bean enables the feature'
        'Double' | 'double'  | 900d   | WITHOUT_FEATURE | ON            | 'the bean disables the feature that is on by configuration'
        'Double' | 'double'  | 900d   | WITHOUT_FEATURE | [:]           | 'the bean disables the feature'
        'Float'  | 'float'   | 900f   | ''              | ON            | 'the feature is on by configuration'
        'Float'  | 'float'   | 900f   | WITH_FEATURE    | [:]           | 'the bean enables the feature'
        'Float'  | 'float'   | 900f   | WITHOUT_FEATURE | ON            | 'the bean disables the feature that is on by configuration'
        'Float'  | 'float'   | 900f   | WITHOUT_FEATURE | [:]           | 'the bean disables the feature'
    }

    @Unroll
    void "a bean that writes only #written is not affected by the serializers registered for #registered"() {
        given: 'two serializers of the other floating-point type, neither of which is primary'
        String source = """
package test;
$IMPORTS
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import jakarta.inject.Singleton;
import java.io.IOException;

@Serdeable
$typeAnnotation
record Test(String name, $written value) {
}

@Singleton
class FirstSerializer implements Serializer<$registered> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends $registered> type, $registered value) throws IOException {
        encoder.encodeString("first " + value);
    }
}

@Singleton
class SecondSerializer implements Serializer<$registered> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends $registered> type, $registered value) throws IOException {
        encoder.encodeString("second " + value);
    }
}
"""
        Closure<Object> bean = { ApplicationContext ctx -> newInstance(ctx, 'test.Test', ['a', number] as Object[]) }

        when:
        def context = buildContext('test.Test', source, true, configuration)

        then: 'the generated serializer writes the bean, without resolving a serializer of the other type'
        specificSerializer(context, 'test.Test').class.name == 'test.SerdeTestSerializer'
        writeJson(jsonMapper, bean(context)) == '{"name":"a","value":900}'

        and: 'as the runtime serializers do'
        writtenByBoth('test.Test', source, configuration, bean) == ['{"name":"a","value":900}', '{"name":"a","value":900}']

        cleanup:
        context.close()

        where:
        written  | registered | number | typeAnnotation | configuration
        'double' | 'Float'    | 900d   | ''             | ON
        'double' | 'Float'    | 900d   | WITH_FEATURE   | [:]
        'float'  | 'Double'   | 900f   | ''             | ON
        'Float'  | 'Double'   | 900f   | WITH_FEATURE   | [:]
    }

    void "a serializer of a floating-point type that the application registered leaves a bean without such a property to its generated serializer"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
import io.micronaut.context.annotation.Primary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import jakarta.inject.Singleton;
import java.io.IOException;

@Serdeable
record Test(String name, int count, List<Double> list) {
}

@Singleton
@Primary
class TextSerializer implements Serializer<Double> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Double> type, Double value) throws IOException {
        encoder.encodeString("text " + value);
    }
}
""", true, ON)

        expect:
        specificSerializer(context, 'test.Test').class.name == 'test.SerdeTestSerializer'
        writeJson(jsonMapper, newInstance(context, 'test.Test', ['a', 900, [900d]] as Object[])) ==
            '{"name":"a","count":900,"list":["text 900.0"]}'

        cleanup:
        context.close()
    }

    @Unroll
    void "a serializer of #type that the application registered writes the #property property of a bean with #other when #where"() {
        given: 'a serializer of the application that the registry selects for a scalar type'
        String source = """
package test;
$IMPORTS
import io.micronaut.context.annotation.Primary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.math.BigInteger;

@Serdeable
$typeAnnotation
record Test($other, $property id) {
}

@Singleton
@Primary
class TextSerializer implements Serializer<$type> {
    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends $type> type, $type value) throws IOException {
        encoder.encodeString("text " + value);
    }
}
"""
        Closure<Object> bean = { ApplicationContext ctx -> newInstance(ctx, 'test.Test', [first, value] as Object[]) }

        when:
        def context = buildContext('test.Test', source, true, configuration)

        then: 'the generated serializer, which writes the property itself, leaves the bean to the runtime serializer'
        specificSerializer(context, 'test.Test').class.name != 'test.SerdeTestSerializer'

        and: 'the same is written with the generated serializers on and off'
        writtenByBoth('test.Test', source, configuration, bean) == [json, json]

        cleanup:
        context.close()

        where:
        type         | property     | value       | other           | first | typeAnnotation  | configuration | json
        'Integer'    | 'Integer'    | 7           | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text 7"}'
        'Integer'    | 'Integer'    | 7           | 'double weight' | 900d  | WITH_FEATURE    | [:]           | '{"weight":900,"id":"text 7"}'
        'Integer'    | 'Integer'    | 7           | 'double weight' | 900d  | WITHOUT_FEATURE | ON            | '{"weight":900.0,"id":"text 7"}'
        'Integer'    | 'Integer'    | 7           | 'double weight' | 900d  | WITHOUT_FEATURE | [:]           | '{"weight":900.0,"id":"text 7"}'
        'Integer'    | 'int'        | 7           | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text 7"}'
        'Integer'    | 'Integer'    | 7           | 'List<Double> list' | [900d] | ''         | ON            | '{"list":[900],"id":"text 7"}'
        'Long'       | 'long'       | 7L          | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text 7"}'
        'Short'      | 'Short'      | 7 as short  | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text 7"}'
        'Byte'       | 'byte'       | 7 as byte   | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text 7"}'
        'Boolean'    | 'boolean'    | true        | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text true"}'
        'Character'  | 'char'       | 'c' as char | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text c"}'
        'String'     | 'String'     | 'x'         | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text x"}'
        'String'     | 'String'     | 'x'         | 'double weight' | 900d  | WITH_FEATURE    | [:]           | '{"weight":900,"id":"text x"}'
        'BigInteger' | 'BigInteger' | 7G          | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text 7"}'
        'BigDecimal' | 'BigDecimal' | 7.5G        | 'double weight' | 900d  | ''              | ON            | '{"weight":900,"id":"text 7.5"}'

        where = configuration ? (typeAnnotation ? 'the bean disables the feature that is on by configuration' : 'the feature is on by configuration')
            : (typeAnnotation == WITH_FEATURE ? 'the bean enables the feature' : 'the bean disables the feature')
    }

    @Unroll
    void "a bean of every scalar type keeps its generated serializer when #where"() {
        given: 'a property of each type that a generated serializer writes itself, and the serializers of Micronaut Serialization'
        String source = """
package test;
$IMPORTS
import java.math.BigInteger;

@Serdeable
$typeAnnotation
record Test(boolean flag, Boolean boxedFlag, byte tiny, Byte boxedTiny, short small, Short boxedSmall,
            char letter, Character boxedLetter, int count, Integer boxedCount, long total, Long boxedTotal,
            float single, Float boxedSingle, double weight, Double boxedWeight,
            String name, BigInteger big, BigDecimal exact) {
}
"""
        Closure<Object> bean = { ApplicationContext ctx ->
            newInstance(ctx, 'test.Test', [
                true, true, 1 as byte, 1 as byte, 2 as short, 2 as short,
                'c' as char, 'c' as char, 3, 3, 4L, 4L,
                900f, 900f, 900d, 900d,
                'a', 5G, 6.5G
            ] as Object[])
        }
        String json = '{"flag":true,"boxedFlag":true,"tiny":1,"boxedTiny":1,"small":2,"boxedSmall":2,' +
            '"letter":99,"boxedLetter":99,"count":3,"boxedCount":3,"total":4,"boxedTotal":4,' +
            '"single":900,"boxedSingle":900,"weight":900,"boxedWeight":900,"name":"a","big":5,"exact":6.5}'

        when:
        def context = buildContext('test.Test', source, true, configuration)

        then: 'the serializers the registry selects are the built-in ones'
        specificSerializer(context, 'test.Test').class.name == 'test.SerdeTestSerializer'

        and:
        writtenByBoth('test.Test', source, configuration, bean) == [json, json]

        cleanup:
        context.close()

        where:
        typeAnnotation | configuration | where
        ''             | ON            | 'the feature is on by configuration'
        WITH_FEATURE   | [:]           | 'the bean enables the feature'
    }

    @Unroll
    void "a bean with #what has no generated serializer"() {
        given:
        def context = buildContext('test.Test', """
package test;
$IMPORTS
@Serdeable
$typeAnnotation
record Test(String name, $propertyAnnotation double value) {
}
""", true, [:])

        when:
        context.classLoader.loadClass('test.SerdeTestSerializer')

        then:
        thrown(ClassNotFoundException)
        writeJson(jsonMapper, newInstance(context, 'test.Test', ['a', 900d] as Object[])) == '{"name":"a","value":900}'

        cleanup:
        context.close()

        where:
        what                                 | typeAnnotation                                                                    | propertyAnnotation
        'a property that sets the feature'   | ''                                                                                | WITH_FEATURE
        'a property with the shape'          | ''                                                                                | NUMBER_INT
        'another feature beside the feature' | '@Features(with = {"WRITE_WHOLE_FLOATS_AS_INTEGERS", "WRITE_SORTED_MAP_ENTRIES"})' | ''
    }

    @Unroll
    void "a bean that #sets the feature is read by the runtime deserializer, which uses a deserializer the application registered"() {
        given: 'a deserializer of the application that the registry selects for Integer'
        String source = """
package test;
$IMPORTS
import io.micronaut.context.annotation.Primary;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Deserializer;
import jakarta.inject.Singleton;
import java.io.IOException;

@Serdeable
$typeAnnotation
record Test(String name, Integer id, double value) {
}

@Singleton
@Primary
class ItemDeserializer implements Deserializer<Integer> {
    @Override
    public Integer deserialize(Decoder decoder, DecoderContext context, Argument<? super Integer> type) throws IOException {
        return Integer.valueOf(decoder.decodeString().substring("item-".length()));
    }
}
"""
        String json = '{"name":"a","id":"item-7","value":900}'

        expect: 'the bean keeps its generated serializer and has no generated deserializer'
        [[:], ['micronaut.serde.deserialization.disable-generated-deserializer': true]].collect { Map<String, Object> properties ->
            def context = buildContext('test.Test', source, true, properties)
            try {
                context.classLoader.loadClass('test.SerdeTestSerializer')
                assert !hasClass(context, 'test.SerdeTestDeserializer')
                def read = jsonMapper.readValue(json, argumentOf(context, 'test.Test'))
                [read.name, read.id, read.value]
            } finally {
                context.close()
            }
        } == [['a', 7, 900d], ['a', 7, 900d]]

        where:
        sets       | typeAnnotation
        'enables'  | WITH_FEATURE
        'disables' | WITHOUT_FEATURE
    }

    private static boolean hasClass(ApplicationContext context, String className) {
        try {
            context.classLoader.loadClass(className)
            return true
        } catch (ClassNotFoundException ignored) {
            return false
        }
    }

    void "the feature of a bean reaches the beans it holds"() {
        given:
        def context = buildContext('test.Outer', """
package test;
$IMPORTS
@Serdeable
$WITH_FEATURE
record Outer(double value, Inner inner, List<Inner> inners, Map<String, Inner> byName, Object any) {
}

@Serdeable
record Inner(double value, List<Double> values) {
}
""", true, [:])
        def inner = newInstance(context, 'test.Inner', [900d, [900d]] as Object[])
        def outer = newInstance(context, 'test.Outer', [900d, inner, [inner], [a: inner], inner] as Object[])

        expect:
        specificSerializer(context, 'test.Outer').class.name == 'test.SerdeOuterSerializer'
        writeJson(jsonMapper, outer) == '{"value":900,"inner":{"value":900,"values":[900]},' +
            '"inners":[{"value":900,"values":[900]}],"byName":{"a":{"value":900,"values":[900]}},' +
            '"any":{"value":900,"values":[900]}}'

        and: 'the bean is written without the feature where it is not held by a bean that has it'
        writeJson(jsonMapper, inner) == '{"value":900.0,"values":[900.0]}'

        cleanup:
        context.close()
    }

    void "a bean written without the feature first is written with it where a bean that has the feature holds it"() {
        given:
        def context = buildContext('test.Outer', """
package test;
$IMPORTS
@Serdeable
$WITH_FEATURE
record Outer(double value, Inner inner) {
}

@Serdeable
record Inner(double value) {
}
""", true, [:])
        def inner = newInstance(context, 'test.Inner', [900d] as Object[])
        def outer = newInstance(context, 'test.Outer', [900d, inner] as Object[])

        expect:
        writeJson(jsonMapper, inner) == '{"value":900.0}'
        writeJson(jsonMapper, outer) == '{"value":900,"inner":{"value":900}}'
        writeJson(jsonMapper, inner) == '{"value":900.0}'

        cleanup:
        context.close()
    }

    void "an encoder that does not say it allows it is written a whole value as it is"() {
        given: 'the serializers of a context that has the feature'
        def context = ApplicationContext.run(ON)
        def registry = context.getBean(SerdeRegistry)
        def encoderContext = registry.newEncoderContext(Object)
        def doubles = registry.findSerializer(Argument.DOUBLE).createSpecific(encoderContext, Argument.DOUBLE)
        def floats = registry.findSerializer(Argument.FLOAT).createSpecific(encoderContext, Argument.FLOAT)
        Argument<double[]> arrayType = Argument.of(double[])
        def arrays = registry.findSerializer(arrayType).createSpecific(encoderContext, arrayType)

        when: 'the encoder of a format that allows it, and an encoder that forwards to it and inherits the default'
        def allowed = JsonNodeEncoder.create()
        def target = JsonNodeEncoder.create()
        def forwarding = new ForwardingEncoder(delegate: target)

        then:
        allowed.allowsWholeFloatsAsIntegers()
        !forwarding.allowsWholeFloatsAsIntegers()

        when:
        doubles.serialize(allowed, encoderContext, Argument.DOUBLE, 900d)
        doubles.serialize(forwarding, encoderContext, Argument.DOUBLE, 900d)

        then: 'the forwarding encoder is called with the double'
        allowed.completedValue.value instanceof Long
        allowed.completedValue.value == 900L
        target.completedValue.value instanceof Double
        target.completedValue.value == 900d

        when:
        target = JsonNodeEncoder.create()
        floats.serialize(new ForwardingEncoder(delegate: target), encoderContext, Argument.FLOAT, 900f)

        then:
        target.completedValue.value instanceof Float

        when:
        target = JsonNodeEncoder.create()
        arrays.serialize(new ForwardingEncoder(delegate: target), encoderContext, arrayType, [900d, 0.5d] as double[])

        then:
        target.completedValue.values().collect { it.value.class } == [Double, Double]

        cleanup:
        context.close()
    }

    /**
     * An encoder written before the feature that forwards every call to another encoder: it does not say whether
     * a whole floating-point value can be written as an integer.
     */
    static class ForwardingEncoder implements Encoder {
        @Delegate(excludes = ['allowsWholeFloatsAsIntegers', 'encodeArray', 'encodeObject'])
        Encoder delegate

        @Override
        Encoder encodeArray(Argument<?> type) throws IOException {
            new ForwardingEncoder(delegate: delegate.encodeArray(type))
        }

        @Override
        Encoder encodeObject(Argument<?> type) throws IOException {
            new ForwardingEncoder(delegate: delegate.encodeObject(type))
        }
    }

    /**
     * Whether a generated serializer has the field that holds the feature of the context it was created with.
     */
    private static boolean readsFeatureFromContext(ApplicationContext context, String serializerClassName) {
        context.classLoader.loadClass(serializerClassName).declaredFields.any { it.name == 'wholeFloats' }
    }

    private static Object specificSerializer(ApplicationContext context, String className) {
        def type = Argument.of(context.classLoader.loadClass(className))
        def registry = context.getBean(SerdeRegistry)
        def specific = registry.findSerializer(type).createSpecific(registry.newEncoderContext(Object), type)
        specific.respondsTo('getSerializer') ? specific.getSerializer() : specific
    }
}
