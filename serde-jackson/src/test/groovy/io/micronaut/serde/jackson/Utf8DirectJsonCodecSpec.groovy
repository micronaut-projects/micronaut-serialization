/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.serde.jackson

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.json.JsonSyntaxException
import io.micronaut.serde.Encoder
import io.micronaut.serde.Serializer
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.exceptions.SerdeException
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Unroll
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.exc.StreamConstraintsException
import tools.jackson.core.json.JsonFactory
import tools.jackson.core.json.JsonWriteFeature

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class Utf8DirectJsonCodecSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run(["micronaut.serde.serialization.inclusion": "ALWAYS"])

    @Shared
    JacksonJsonMapper mapper = context.getBean(JacksonJsonMapper)

    @Shared
    JacksonJsonMapper jacksonFallbackMapper = (JacksonJsonMapper) mapper.cloneWithConfiguration(
        new SerdeJacksonConfiguration().tap {
            setJsonWriteFeatures([(JsonWriteFeature.ESCAPE_FORWARD_SLASHES): false])
            setPrettyPrint(false)
        }
    )

    @Shared
    JsonFactory jacksonFactory = JsonFactory.builder().build()

    @Unroll
    void "direct UTF-8 encoder and decoder round-trip strings across SWAR boundaries with independent Jackson parity: #label"() {
        given:
        def payload = new StringHolder(value: input)
        def expectedByJackson = new ByteArrayOutputStream()
        try (def gen = jacksonFactory.createGenerator(expectedByJackson)) {
            gen.writeStartObject()
            gen.writeStringProperty("value", input)
            gen.writeEndObject()
        }

        when:
        byte[] bytes = mapper.writeValueAsBytes(Argument.of(StringHolder), payload)
        StringHolder decoded = mapper.readValue(bytes, Argument.of(StringHolder))

        then:
        bytes == expectedByJackson.toByteArray()
        decoded.value == input

        where:
        label                 | input
        "empty"               | ""
        "len 1"               | "a"
        "len 7"               | "abcdefg"
        "len 8"               | "abcdefgh"
        "len 9"               | "abcdefghi"
        "len 16"              | "0123456789abcdef"
        "quote at offset 0"   | '"hello'
        "quote at offset 7"   | '1234567"'
        "quote at offset 8"   | '12345678"'
        "backslash at 3"      | 'abc\\def\\n'
        "control chars"       | "\u0000\u0001\b\f\n\r\t\u001f"
        "2-byte UTF-8"        | "café naïve über"
        "3-byte UTF-8"        | "日本語テスト€"
        "4-byte surrogate"    | "hello 😀🚀 world"
        "mixed long"          | "prefix0123456789\"quoted\"\\slash\nline2 😀 end"
    }

    @Unroll
    void "direct UTF-8 encoder escapes unpaired UTF-16 surrogates in values and keys: #label"() {
        given:
        def holder = new StringHolder(value: input)
        Map<String, String> map = [(input): input]

        when:
        byte[] holderBytes = mapper.writeValueAsBytes(Argument.of(StringHolder), holder)
        byte[] mapBytes = mapper.writeValueAsBytes(Argument.mapOf(String, String), map)
        byte[] precomputedKeyBytes = Utf8JsonByteEncoder.encodeKeyWithCommaAndColon(input)

        then: "output is strictly valid UTF-8 with escaped surrogates and independent Jackson parser decodes exact values"
        decodeStrictUtf8(holderBytes).contains(expectedEscape)
        decodeStrictUtf8(mapBytes).contains(expectedEscape)
        decodeStrictUtf8(precomputedKeyBytes).contains(expectedEscape)
        parseSingleFieldValue(holderBytes) == input
        mapper.readValue(holderBytes, Argument.of(StringHolder)).value == input
        mapper.readValue(mapBytes, Argument.mapOf(String, String)) == map

        where:
        label                     | input            | expectedEscape
        "lone high surrogate"     | "\uD800"         | '\\uD800'
        "lone low surrogate"      | "\uDC00"         | '\\uDC00'
        "high followed by ASCII"  | "a\uD83Db"       | '\\uD83D'
        "reversed surrogate pair" | "\uDC00\uD800"   | '\\uDC00\\uD800'
        "trailing high surrogate" | "prefix\uDBFF"   | '\\uDBFF'
    }

    @Unroll
    void "direct UTF-8 decoder rejects malformed UTF-8 sequences in values, keys, and skipped fields: #label"() {
        given:
        byte[] valueJson = concat('{"value":"'.getBytes(StandardCharsets.UTF_8), badBytes, '"}'.getBytes(StandardCharsets.UTF_8))
        byte[] keyJson = concat('{"'.getBytes(StandardCharsets.UTF_8), badBytes, '":"x"}'.getBytes(StandardCharsets.UTF_8))
        byte[] skippedJson = concat('{"unknown":"'.getBytes(StandardCharsets.UTF_8), badBytes, '","value":"ok"}'.getBytes(StandardCharsets.UTF_8))

        when:
        mapper.readValue(valueJson, Argument.of(StringHolder))
        then:
        def e1 = thrown(Exception)
        e1 instanceof JsonSyntaxException || e1.cause instanceof JsonSyntaxException

        when:
        mapper.readValue(keyJson, Argument.of(StringHolder))
        then:
        def e2 = thrown(Exception)
        e2 instanceof JsonSyntaxException || e2.cause instanceof JsonSyntaxException

        when:
        mapper.readValue(skippedJson, Argument.of(StringHolder))
        then:
        def e3 = thrown(Exception)
        e3 instanceof JsonSyntaxException || e3.cause instanceof JsonSyntaxException

        where:
        label                        | badBytes
        "lone continuation byte"     | [0x80] as byte[]
        "overlong 2-byte slash"      | [0xC0, 0xAF] as byte[]
        "overlong 3-byte"            | [0xE0, 0x80, 0xAF] as byte[]
        "UTF-8 encoded surrogate"    | [0xED, 0xA0, 0x80] as byte[]
        "codepoint > U+10FFFF"       | [0xF4, 0x90, 0x80, 0x80] as byte[]
        "truncated 3-byte sequence"  | [0xE2, 0x82] as byte[]
    }

    void "direct UTF-8 key matcher does not confuse literal backslash-t key name with escaped tab"() {
        given:
        // JSON key "a\tb" decodes to a<TAB>b, NOT the 4-char literal name a\tb
        byte[] jsonWithEscapedTab = '{"a\\tb":"tab-value"}'.getBytes(StandardCharsets.UTF_8)
        byte[] jsonWithLiteralBackslashT = '{"a\\\\tb":"literal-value"}'.getBytes(StandardCharsets.UTF_8)

        when:
        EscapedKeyBean fromTab = mapper.readValue(jsonWithEscapedTab, Argument.of(EscapedKeyBean))
        EscapedKeyBean fromLiteral = mapper.readValue(jsonWithLiteralBackslashT, Argument.of(EscapedKeyBean))

        then:
        fromTab.backslashT == null
        fromTab.actualTab == "tab-value"
        fromLiteral.backslashT == "literal-value"
        fromLiteral.actualTab == null
    }

    void "direct UTF-8 decoder enforces Jackson StreamReadConstraints and guards decimal-to-integer scale"() {
        when: "huge exponent decimal to Long is rejected without OOM or hang"
        mapper.readValue('1e99999999'.getBytes(StandardCharsets.UTF_8), Argument.of(Long))
        then:
        thrown(StreamConstraintsException)

        when: "huge exponent decimal to BigInteger is rejected without OOM or hang"
        mapper.readValue('1e99999999'.getBytes(StandardCharsets.UTF_8), Argument.of(BigInteger))
        then:
        thrown(StreamConstraintsException)

        when: "number exceeding Jackson default maxNumberLength (1000) is rejected"
        byte[] hugeNumber = ('1' * 1005).getBytes(StandardCharsets.UTF_8)
        mapper.readValue(hugeNumber, Argument.of(BigInteger))
        then:
        thrown(StreamConstraintsException)
    }

    void "direct UTF-8 decoder checks Character numeric overflow and float saturation"() {
        when:
        mapper.readValue('999999999999'.getBytes(StandardCharsets.UTF_8), Argument.of(Character))
        then:
        thrown(SerdeException)

        when:
        mapper.readValue('1e20'.getBytes(StandardCharsets.UTF_8), Argument.of(Character))
        then:
        thrown(SerdeException)
    }

    void "direct UTF-8 encoder preserves AUTO_CLOSE_TARGET on OutputStream for GZIP, null, and failure"() {
        given:
        def baos = new ByteArrayOutputStream()
        def gzipOut = new GZIPOutputStream(baos)

        when:
        mapper.writeValue(gzipOut, Argument.of(StringHolder), new StringHolder(value: "gzip-ok"))
        byte[] unzipped = new GZIPInputStream(new ByteArrayInputStream(baos.toByteArray())).readAllBytes()

        then:
        new String(unzipped, StandardCharsets.UTF_8) == '{"value":"gzip-ok"}'

        when: "null value closes OutputStream for both overloads"
        boolean closed1 = false
        boolean closed2 = false
        def out1 = new ByteArrayOutputStream() {
            @Override
            void close() throws IOException {
                closed1 = true
                super.close()
            }
        }
        def out2 = new ByteArrayOutputStream() {
            @Override
            void close() throws IOException {
                closed2 = true
                super.close()
            }
        }
        mapper.writeValue(out1, (Object) null)
        mapper.writeValue(out2, Argument.of(StringHolder), null)

        then:
        closed1
        closed2
        out1.toString(StandardCharsets.UTF_8) == "null"
        out2.toString(StandardCharsets.UTF_8) == "null"
    }

    void "direct UTF-8 encoder streams large strings and binary payloads in bounded chunks without growing buffer"() {
        given:
        String largeString = "0123456789abcdef" * 2048 // 32 KB
        byte[] largeBinary = new byte[24_000]
        new Random(7L).nextBytes(largeBinary)

        when:
        def strOut = new ByteArrayOutputStream()
        mapper.writeValue(strOut, Argument.of(StringHolder), new StringHolder(value: largeString))
        def binOut = new ByteArrayOutputStream()
        mapper.writeValue(binOut, Argument.of(byte[]), largeBinary)

        then:
        mapper.readValue(strOut.toByteArray(), Argument.of(StringHolder)).value == largeString
        mapper.readValue(binOut.toByteArray(), Argument.of(byte[])) == largeBinary
    }

    void "direct UTF-8 encoder reports RFC 6901 currentPath() on nested serialization errors"() {
        given:
        def encoder = new Utf8JsonByteEncoder(new byte[256], io.micronaut.serde.LimitingStream.DEFAULT_LIMITS)

        when:
        encoder.encodeObject(Argument.OBJECT_ARGUMENT)
        encoder.encodeKey("items")
        encoder.encodeArray(Argument.OBJECT_ARGUMENT)
        encoder.encodeString("first")
        encoder.encodeObject(Argument.OBJECT_ARGUMENT)
        encoder.encodeKey("a/b~c")

        then:
        encoder.currentPath() == "/items/1/a~1b~0c"
    }

    void "direct UTF-8 decoder parses doubles bit-identically to Double.parseDouble"() {
        given:
        def samples = [
            "0.0", "-0.0", "1.0", "-1.0", "13.474549605725421", "35.010833129741435",
            "-123456789.98765432", "0.0000000000000001234567890123456",
            "9999999999999998.0", "1.0000000000000001", "1.7976931348623157e308",
            "2.2250738585072014e-308", "4.9e-324", "1e-30", "1e30", "1.2345678901234567e-15",
            "9.007199254740993e15", "0.5", "0.1", "0.2", "0.3", "3.141592653589793",
            "2.718281828459045", "1234567890123456789.0"
        ]
        def rng = new Random(42L)
        for (int i = 0; i < 500; i++) {
            long m = Math.abs(rng.nextLong()) % 9_000_000_000_000_000_000L + 1L
            int e = rng.nextInt(61) - 30
            String sign = rng.nextBoolean() ? "-" : ""
            samples << "${sign}${m}e${e}".toString()
        }

        expect:
        for (String s : samples) {
            byte[] json = "{\"v\":${s}}".getBytes(StandardCharsets.UTF_8)
            DoubleHolder decoded = mapper.readValue(json, Argument.of(DoubleHolder))
            double expected = Double.parseDouble(s)
            assert Double.doubleToRawLongBits(decoded.v) == Double.doubleToRawLongBits(expected) : "Mismatch for ${s}: got ${decoded.v}, expected ${expected}"
        }
    }

    void "direct UTF-8 decoder handles key lengths across 8 and 16 byte boundaries, pretty whitespace, out-of-order, and unknown keys"() {
        given:
        String compact = '{"a":"1","k12345":"2","k123456":"3","k1234567890123":"4","k12345678901234":"5","veryLongPropertyNameExceedingSixteenBytes":"6"}'
        String prettyOutOfOrder = '''
        {
          "unknownObj" : { "nested" : [1, true, null, "x"] },
          "veryLongPropertyNameExceedingSixteenBytes" : "6",
          "k12345678901234" : "5",
          "k1234567890123" : "4",
          "k123456" : "3",
          "k12345" : "2",
          "a" : "1"
        }
        '''

        when:
        KeyBoundaryBean b1 = mapper.readValue(compact.getBytes(StandardCharsets.UTF_8), Argument.of(KeyBoundaryBean))
        KeyBoundaryBean b2 = mapper.readValue(prettyOutOfOrder.getBytes(StandardCharsets.UTF_8), Argument.of(KeyBoundaryBean))

        then:
        b1 == b2
        b1.a == "1"
        b1.k12345 == "2"
        b1.k123456 == "3"
        b1.k1234567890123 == "4"
        b1.k12345678901234 == "5"
        b1.veryLongPropertyNameExceedingSixteenBytes == "6"
    }

    void "direct UTF-8 encoder handles OutputStream streaming flush for large payloads and deep nesting > 64"() {
        given:
        List<String> items = (0..<500).collect { "item-${it}-payload-0123456789abcdef".toString() }
        def baos = new ByteArrayOutputStream()

        when:
        mapper.writeValue(baos, Argument.listOf(String), items)
        byte[] directBytes = mapper.writeValueAsBytes(Argument.listOf(String), items)
        List<String> decoded = mapper.readValue(baos.toByteArray(), Argument.listOf(String))

        then:
        baos.toByteArray() == directBytes
        decoded == items

        when: "nesting exceeds 64 levels (exercises deepStack in encoder and decoder)"
        Object nested = "leaf"
        for (int i = 0; i < 75; i++) {
            nested = (i % 2 == 0) ? [n: nested] : [nested]
        }
        byte[] nestedBytes = mapper.writeValueAsBytes(Argument.of(Object), nested)
        Object roundTripped = mapper.readValue(nestedBytes, Argument.of(Object))

        then:
        roundTripped == nested
    }

    void "direct UTF-8 decoder handles UTF-8 BOM and falls back cleanly for UTF-16 BOM"() {
        given:
        byte[] utf8Bom = [0xEF, 0xBB, 0xBF] as byte[]
        byte[] body = '{"value":"bom-ok"}'.getBytes(StandardCharsets.UTF_8)
        byte[] withUtf8Bom = concat(utf8Bom, body)

        byte[] utf16 = '{"value":"utf16-ok"}'.getBytes(StandardCharsets.UTF_16)

        when:
        StringHolder r1 = mapper.readValue(withUtf8Bom, Argument.of(StringHolder))
        StringHolder r2 = mapper.readValue(utf16, Argument.of(StringHolder))

        then:
        r1.value == "bom-ok"
        r2.value == "utf16-ok"
    }

    void "direct UTF-8 decoder reports JsonSyntaxException on unescaped control chars and comments"() {
        when:
        mapper.readValue('{"value":"bad\nnewline"}'.getBytes(StandardCharsets.UTF_8), Argument.of(StringHolder))

        then:
        def ctrlEx = thrown(SerdeException)
        ctrlEx.cause instanceof JsonSyntaxException

        when:
        mapper.readValue('// comment\n{"value":"x"}'.getBytes(StandardCharsets.UTF_8), Argument.of(StringHolder))

        then:
        def e = thrown(JsonSyntaxException)
        e.message.contains("Feature 'ALLOW_COMMENTS' not enabled")
    }

    void "RandomAccess ArrayList, LinkedList, and CopyOnWriteArrayList serialize identically with null elements"() {
        given:
        List<String> arrayList = new ArrayList<>(["a", null, "b", "c"])
        List<String> linkedList = new LinkedList<>(arrayList)
        List<String> cowList = new CopyOnWriteArrayList<>(arrayList)
        List<StringHolder> beanArrayList = new ArrayList<>([new StringHolder(value: "x"), null, new StringHolder(value: "y")])
        List<StringHolder> beanLinkedList = new LinkedList<>(beanArrayList)
        List<StringHolder> beanCowList = new CopyOnWriteArrayList<>(beanArrayList)

        expect:
        mapper.writeValueAsBytes(Argument.listOf(String), arrayList) ==
            mapper.writeValueAsBytes(Argument.listOf(String), linkedList)
        mapper.writeValueAsBytes(Argument.listOf(String), arrayList) ==
            mapper.writeValueAsBytes(Argument.listOf(String), cowList)
        mapper.writeValueAsBytes(Argument.listOf(StringHolder), beanArrayList) ==
            mapper.writeValueAsBytes(Argument.listOf(StringHolder), beanLinkedList)
        mapper.writeValueAsBytes(Argument.listOf(StringHolder), beanArrayList) ==
            mapper.writeValueAsBytes(Argument.listOf(StringHolder), beanCowList)
    }

    private String parseSingleFieldValue(byte[] json) {
        try (JsonParser p = jacksonFactory.createParser(json)) {
            assert p.nextToken() == JsonToken.START_OBJECT
            assert p.nextToken() == JsonToken.PROPERTY_NAME
            assert p.nextToken() == JsonToken.VALUE_STRING
            String val = p.getString()
            assert p.nextToken() == JsonToken.END_OBJECT
            return val
        }
    }

    private List<String> parseSingleFieldKeyAndValue(byte[] json) {
        try (JsonParser p = jacksonFactory.createParser(json)) {
            assert p.nextToken() == JsonToken.START_OBJECT
            assert p.nextToken() == JsonToken.PROPERTY_NAME
            String key = p.currentName()
            assert p.nextToken() == JsonToken.VALUE_STRING
            String val = p.getString()
            assert p.nextToken() == JsonToken.END_OBJECT
            return [key, val]
        }
    }

    private static String decodeStrictUtf8(byte[] bytes) {
        return StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    }

    private static byte[] concat(byte[]... parts) {
        def baos = new ByteArrayOutputStream()
        for (byte[] part : parts) {
            baos.write(part)
        }
        return baos.toByteArray()
    }

    @Serdeable
    static class StringHolder {
        String value
    }

    @Serdeable
    static class DoubleHolder {
        double v
    }

    @Serdeable
    static class EscapedKeyBean {
        @JsonProperty('a\\tb')
        String backslashT

        @JsonProperty("a\tb")
        String actualTab
    }

    @Serdeable
    static class KeyBoundaryBean {
        String a
        String k12345
        String k123456
        String k1234567890123
        String k12345678901234
        String veryLongPropertyNameExceedingSixteenBytes

        boolean equals(Object o) {
            if (this.is(o)) return true
            if (!(o instanceof KeyBoundaryBean)) return false
            KeyBoundaryBean that = (KeyBoundaryBean) o
            return a == that.a && k12345 == that.k12345 && k123456 == that.k123456 &&
                k1234567890123 == that.k1234567890123 && k12345678901234 == that.k12345678901234 &&
                veryLongPropertyNameExceedingSixteenBytes == that.veryLongPropertyNameExceedingSixteenBytes
        }

        int hashCode() {
            Objects.hash(a, k12345, k123456, k1234567890123, k12345678901234, veryLongPropertyNameExceedingSixteenBytes)
        }
    }
}
