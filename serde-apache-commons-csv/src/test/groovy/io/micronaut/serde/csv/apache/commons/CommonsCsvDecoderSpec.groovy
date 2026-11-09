package io.micronaut.serde.csv.apache.commons

import io.micronaut.core.type.Argument
import io.micronaut.serde.csv.CsvDecoder
import io.micronaut.serde.csv.apache.commons.decoder.DefaultCsvDecoder
import io.micronaut.serde.csv.error.CsvException
import io.micronaut.serde.csv.introspection.CsvFormatConfig
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

import java.nio.charset.StandardCharsets

@MicronautTest
class CommonsCsvDecoderSpec extends Specification {

    @Inject
    DefaultCsvDecoder defaultDecoder

    private static final CsvFormatConfig DEFAULT_CONFIG = CsvFormatConfig.DEFAULT

    void "test decode simple csv with default decoder"() throws CsvException {
        when:
        def records = defaultDecoder.decode("name,age\nAlice,30\nBob,25", DEFAULT_CONFIG)

        then:
        records.count { true } == 2
        records[0] == [name: "Alice", age: "30"]
        records[1] == [name: "Bob", age: "25"]
    }

    void "test decode csv with custom header using default decoder"() {
        when:
        def records = defaultDecoder.decode("30,Alice\n25,Bob", ["age", "name"])

        then:
        records.count { true } == 2
        records[0] == [age: "30", name: "Alice"]
    }

    void "test decode empty csv with default decoder"() throws CsvException {
        when:
        def records = defaultDecoder.decode("", DEFAULT_CONFIG)

        then:
        records.count { true } == 0
    }

    void "test decode csv with special characters using default decoder"() throws CsvException {
        when:
        def records = defaultDecoder.decode('name,age\nAlice ""The Great"",30\nBob,25', DEFAULT_CONFIG)

        then:
        records.count { true } == 2
        records[0] == [name: 'Alice "The Great"', age: "30"]
        records[1] == [name: "Bob", age: "25"]
    }

    void "hasNextRow uses resolved format not default"() {
        given:
        def csv = "id;name\n1;Alice\n2;Bob\n"
        def input = new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))
        def decoder = new CommonsCsvDecoder(input)

        expect:
        decoder.hasNextRow()

        when:
        def rowDecoder = (CsvDecoder) decoder.decodeObject(Argument.of(CsvSemiColon))
        then:
        rowDecoder.row().get("name") == "Alice"
        rowDecoder.row().get("id") == "1"
    }

    void "decode csv without trailing newline returns the last row"() {
        when:
        def records = defaultDecoder.decode("name,age\nAlice,30\nBob,25", DEFAULT_CONFIG)

        then:
        records.count { true } == 2
        records[0] == [name: "Alice", age: "30"]
        records[1] == [name: "Bob", age: "25"]
    }

    void "decode csv without trailing newline from input stream returns the last row"() {
        when:
        def csv = "name,age\nAlice,30\nBob,25"
        def input = new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))
        def records = defaultDecoder.decode(input, StandardCharsets.UTF_8, DEFAULT_CONFIG) as List

        then:
        records == [[name: "Alice", age: "30"], [name: "Bob", age: "25"]]
    }
}
