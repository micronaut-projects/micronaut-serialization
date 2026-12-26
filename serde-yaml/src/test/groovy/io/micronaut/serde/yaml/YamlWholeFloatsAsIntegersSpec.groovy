package io.micronaut.serde.yaml

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.serde.LimitingStream
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.yaml.data.Numbers
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/**
 * {@code SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS} with YAML.
 */
class YamlWholeFloatsAsIntegersSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run(['micronaut.serde.serialization.write-whole-floats-as-integers': true])

    @Shared
    YamlObjectMapper mapper = context.getBean(YamlObjectMapper)

    def "a whole floating-point value is written as an integer at the root, in a bean, in a list and in a map"() {
        expect:
        mapper.writeValueAsString(900d) == "900\n"
        mapper.writeValueAsString(new Numbers(null, null, 900d, 900f, null, null)) == "d: 900\nf: 900\n"
        mapper.writeValueAsString(new Numbers(null, null, 0.5d, 0.5f, null, null)) == "d: 0.5\nf: 0.5\n"
        mapper.writeValueAsString([list: [900d, 0.5d], nested: [value: 900f]]) == "list:\n- 900\n- 0.5\nnested:\n  value: 900\n"
    }

    def "the value is written as it is while the feature is off"() {
        given:
        def off = ApplicationContext.run()

        expect:
        off.getBean(YamlObjectMapper).writeValueAsString(new Numbers(null, null, 900d, 900f, null, null)) == "d: 900.0\nf: 900.0\n"

        cleanup:
        off.close()
    }

    def "the encoder of a nested value answers what the encoder of the document answers"() {
        given: 'the serializer of an array, which writes its elements to a child encoder'
        def registry = context.getBean(SerdeRegistry)
        def encoderContext = registry.newEncoderContext(Object)
        def type = Argument.of(double[])
        def serializer = registry.findSerializer(type).createSpecific(encoderContext, type)
        def out = new ByteArrayOutputStream()
        def refused = new ByteArrayOutputStream()

        when: 'an encoder of YAML, and one that refuses a whole value written as an integer'
        serializer.serialize(new YamlEncoder(out, LimitingStream.DEFAULT_LIMITS), encoderContext, type, [900d, 0.5d] as double[])
        serializer.serialize(new RefusingYamlEncoder(refused), encoderContext, type, [900d, 0.5d] as double[])

        then:
        out.toString("UTF-8") == "- 900\n- 0.5\n"
        refused.toString("UTF-8") == "- 900.0\n- 0.5\n"
    }

    static class RefusingYamlEncoder extends YamlEncoder {
        RefusingYamlEncoder(OutputStream out) {
            super(out, LimitingStream.DEFAULT_LIMITS)
        }

        @Override
        boolean allowsWholeFloatsAsIntegers() {
            false
        }
    }
}
