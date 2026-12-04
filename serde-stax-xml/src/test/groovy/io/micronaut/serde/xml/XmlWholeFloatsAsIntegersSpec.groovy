package io.micronaut.serde.xml

import io.micronaut.context.ApplicationContext
import io.micronaut.serde.annotation.SerdeableGenerated
import spock.lang.Specification

/**
 * {@code SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS} with XML.
 */
class XmlWholeFloatsAsIntegersSpec extends Specification {

    def "a whole floating-point value is written #how when the feature is #state"() {
        given:
        ApplicationContext context = ApplicationContext.run(properties)

        expect:
        context.getBean(XmlObjectMapper).writeValueAsString(new Weights()) == xml

        cleanup:
        context.close()

        where:
        properties                                                           | xml
        [:]                                                                  | '<Weights><whole>900.0</whole><single>900.0</single><half>0.5</half></Weights>'
        ['micronaut.serde.serialization.write-whole-floats-as-integers': true] | '<Weights><whole>900</whole><single>900</single><half>0.5</half></Weights>'

        state = properties ? 'on' : 'off'
        how = properties ? 'as an integer' : 'as it is'
    }

    @SerdeableGenerated(skip = true)
    static class Weights {
        double whole = 900d
        float single = 900f
        double half = 0.5d
    }
}
