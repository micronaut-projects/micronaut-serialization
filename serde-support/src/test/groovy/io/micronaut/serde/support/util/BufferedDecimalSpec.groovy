package io.micronaut.serde.support.util

import spock.lang.Specification

class BufferedDecimalSpec extends Specification {

    void "a decimal token #text is buffered as #description"() {
        given:
        double parsed = Double.parseDouble(text)
        Number number = BufferedDecimal.of(text, parsed)

        expect:
        (number instanceof BufferedDecimal) == exact
        !exact || ((BufferedDecimal) number).toExact() == new BigDecimal(text)
        number.doubleValue() == parsed || (Double.isNaN(parsed) && Double.isNaN(number.doubleValue()))

        where:
        text                   | exact | description
        '0.1'                  | false | 'the double, which gives its digits back'
        '0.0'                  | false | 'the double zero'
        '123456789.12345'      | false | 'the double, having fifteen digits'
        '0.1000000000000000'   | false | 'the double, whose trailing zeros change nothing'
        '1700000000.123456789' | true  | 'its digits, which the double loses'
        '1e-324'               | true  | 'its digits, which the double underflows to zero'
        '1e309'                | true  | 'its digits, which the double overflows to infinity'
        '1.23456789012345e-320' | true | 'its digits, which a subnormal double does not hold'
        'NaN'                  | false | 'the double, not being a decimal'
    }
}
