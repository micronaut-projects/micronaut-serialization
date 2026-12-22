package io.micronaut.serde.bson

import com.fasterxml.jackson.annotation.JsonFormat
import io.micronaut.context.ApplicationContext
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.exceptions.SerdeException
import org.bson.BsonDocument
import org.bson.BsonBinaryWriter
import org.bson.io.BasicOutputBuffer
import org.bson.codecs.BsonDocumentCodec
import org.bson.codecs.EncoderContext
import spock.lang.Specification
import spock.lang.Unroll

import java.time.Duration
import java.time.Month

class BsonCoercionPolicySpec extends Specification {

    private static byte[] bson(String json) {
        def buffer = new BasicOutputBuffer()
        def writer = new BsonBinaryWriter(buffer)
        new BsonDocumentCodec().encode(writer, BsonDocument.parse(json), EncoderContext.builder().build())
        writer.flush()
        return buffer.toByteArray()
    }

    def 'the bson decoder honours the strict mode'() {
        given:
        def ctx = ApplicationContext.run(['micronaut.serde.deserialization.coercion-mode': 'STRICT'])
        def mapper = ctx.getBean(BsonBinaryMapper)

        when: 'a bson double read into an integer property'
        mapper.readValue(bson('{"number": 42.5}'), Plain)

        then:
        thrown SerdeException

        when: 'a bson string read into an integer property'
        mapper.readValue(bson('{"number": "42"}'), Plain)

        then:
        thrown SerdeException

        and: 'well shaped values still read'
        mapper.readValue(bson('{"number": 42}'), Plain).number == 42
        mapper.readValue(bson('{"text": "a"}'), Plain).text == 'a'

        cleanup:
        ctx.close()
    }

    def 'the default configuration is unchanged'() {
        given:
        def ctx = ApplicationContext.run()
        def mapper = ctx.getBean(BsonBinaryMapper)

        expect:
        mapper.readValue(bson('{"number": 42.5}'), Plain).number == 42
        mapper.readValue(bson('{"number": "42"}'), Plain).number == 42
        mapper.readValue(bson('{"text": 1234}'), Plain).text == '1234'

        cleanup:
        ctx.close()
    }

    @Unroll
    def 'a bson #json is read into a duration and a month when strings are not read as numbers'() {
        given:
        def ctx = ApplicationContext.run(['micronaut.serde.deserialization.accept-string-as-number': false])
        def mapper = ctx.getBean(BsonBinaryMapper)
        def read = mapper.readValue(bson(json), Temporal)

        expect:
        read.duration == duration
        read.month == month

        cleanup:
        ctx.close()

        where:
        json                                                                                  | duration                              | month
        '{"duration": {"$numberDecimal": "123.456"}, "month": {"$numberDecimal": "9"}}'       | Duration.ofMillis(123456)             | Month.SEPTEMBER
        '{"duration": {"$numberDecimal": "1700000000.123456789"}, "month": 9}'                 | Duration.ofSeconds(1700000000, 123456789) | Month.SEPTEMBER
        '{"duration": {"$numberLong": "123"}, "month": "SEPTEMBER"}'                          | Duration.ofSeconds(123)               | Month.SEPTEMBER
        '{"duration": {"$numberDecimal": "1E+3"}, "month": 9}'                                | Duration.ofSeconds(1000)              | Month.SEPTEMBER
        '{"duration": {"$numberDecimal": "0E+400"}, "month": 9}'                              | Duration.ZERO                         | Month.SEPTEMBER
    }

    @Unroll
    def 'a bson decimal #decimal read as a number is #description'() {
        given: 'scalars are not read as strings, so the month is read from the Decimal128 itself'
        def ctx = ApplicationContext.run([
            'micronaut.serde.deserialization.accept-string-as-number': false,
            'micronaut.serde.deserialization.accept-scalar-as-string': false
        ])
        def mapper = ctx.getBean(BsonBinaryMapper)
        def read = {
            try {
                return mapper.readValue(bson('{"month": {"$numberDecimal": "' + decimal + '"}}'), Temporal).month
            } catch (SerdeException ignored) {
                return 'error'
            }
        }

        expect:
        read() == month

        cleanup:
        ctx.close()

        where:
        decimal | month           | description
        '9'     | Month.SEPTEMBER | 'a month'
        '9.5'   | 'error'         | 'not a month, having a fraction'
        '9.0'   | 'error'         | 'not a month, not being written as a whole number'
    }

    def 'a bson decimal with a fraction is not a month, and one out of range is not a duration'() {
        given:
        def ctx = ApplicationContext.run(['micronaut.serde.deserialization.accept-string-as-number': false])
        def mapper = ctx.getBean(BsonBinaryMapper)

        when:
        mapper.readValue(bson('{"month": {"$numberDecimal": "9.5"}}'), Temporal)

        then:
        thrown SerdeException

        when:
        mapper.readValue(bson('{"duration": {"$numberDecimal": "1E+400"}}'), Temporal)

        then:
        thrown SerdeException

        cleanup:
        ctx.close()
    }

    @Unroll
    def 'a bson #json read into a millisecond duration is #duration whether strings are read as numbers or not (#stringAsNumber)'() {
        given:
        def ctx = ApplicationContext.run(['micronaut.serde.deserialization.accept-string-as-number': stringAsNumber])
        def mapper = ctx.getBean(BsonBinaryMapper)

        expect: 'the type of the token, not its text, decides the unit: a decimal is in seconds and an integer in milliseconds'
        mapper.readValue(bson(json), MillisTemporal).duration == duration

        cleanup:
        ctx.close()

        where:
        [stringAsNumber, json, duration] << [true, false].collectMany { policy ->
            [
                [policy, '{"duration": {"$numberDecimal": "1"}}', Duration.ofSeconds(1)],
                [policy, '{"duration": {"$numberDecimal": "1.5"}}', Duration.ofMillis(1500)],
                [policy, '{"duration": {"$numberLong": "1"}}', Duration.ofMillis(1)],
                [policy, '{"duration": 1}', Duration.ofMillis(1)]
            ]
        }
    }

    @Serdeable
    static class MillisTemporal {
        @JsonFormat(shape = JsonFormat.Shape.NUMBER_INT)
        Duration duration
    }

    @Serdeable
    static class Temporal {
        @JsonFormat(shape = JsonFormat.Shape.NUMBER)
        Duration duration
        Month month
    }

    @Serdeable
    static class Plain {
        Integer number
        String text
    }
}
