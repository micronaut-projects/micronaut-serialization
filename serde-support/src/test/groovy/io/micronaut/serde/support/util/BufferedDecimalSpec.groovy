package io.micronaut.serde.support.util

import spock.lang.Specification

class BufferedDecimalSpec extends Specification {

    void "a decimal token #text is buffered with its digits and scale, and the double it parses to"() {
        given:
        double parsed = Double.parseDouble(text)
        Number number = BufferedDecimal.of(text, parsed)

        expect:
        number instanceof BufferedDecimal
        ((BufferedDecimal) number).toExact() == new BigDecimal(text)
        ((BufferedDecimal) number).toExact().scale() == new BigDecimal(text).scale()
        ((BufferedDecimal) number).toExact().class == BigDecimal
        number.doubleValue() == parsed
        ((BufferedDecimal) number).toBufferedNumber() == parsed

        where:
        text << ['0.1', '0.0', '1.2300', '123456789.12345', '1700000000.123456789', '1e-324', '1e309',
                 '1.23456789012345e-320', '-2.5E3']
    }

    void "a token that is not a decimal is buffered as the double it parses to"() {
        expect:
        BufferedDecimal.of('NaN', Double.NaN).isNaN()
        BufferedDecimal.of('Infinity', Double.POSITIVE_INFINITY) == Double.POSITIVE_INFINITY
    }
}
