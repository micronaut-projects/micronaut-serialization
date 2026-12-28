package io.micronaut.serde.oracle.jdbc.json

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.serde.LimitingStream
import oracle.sql.json.OracleJsonFactory
import spock.lang.Specification

class OracleJdbcJsonGeneratorEncoderSpec extends Specification {
    def 'currentPath'() {
        given:
        def encoder = new OracleJdbcJsonGeneratorEncoder(new OracleJsonFactory().createJsonBinaryGenerator(new ByteArrayOutputStream()), LimitingStream.DEFAULT_LIMITS)

        when:
        def outer = encoder.encodeObject(Argument.VOID)
        outer.encodeKey('foo')
        outer.encodeString('bar')
        then:
        outer.currentPath() == '->foo'

        when:
        outer.encodeKey('')
        outer.encodeString('bar')
        then:
        outer.currentPath() == '->'

        when:
        outer.encodeKey('baz')
        def array = outer.encodeArray(Argument.VOID)
        array.encodeString('foo')
        then:
        array.currentPath() == '->baz->1'
    }

    def 'a whole floating-point value is written #how when the feature is #state'() {
        given:
        def context = ApplicationContext.run(properties)

        expect:
        context.getBean(OracleJdbcJsonTextObjectMapper).writeValueAsString([whole: 900d, single: 900f, half: 0.5d]) == json

        cleanup:
        context.close()

        where:
        properties                                                             | json
        [:]                                                                    | '{"whole":900.0,"single":900.0,"half":0.5}'
        ['micronaut.serde.serialization.write-whole-floats-as-integers': true] | '{"whole":900,"single":900,"half":0.5}'

        state = properties ? 'on' : 'off'
        how = properties ? 'as an integer' : 'as it is'
    }
}
