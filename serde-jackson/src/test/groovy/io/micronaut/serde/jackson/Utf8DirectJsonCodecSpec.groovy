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

import io.micronaut.context.ApplicationContext
import io.micronaut.core.type.Argument
import io.micronaut.json.JsonSyntaxException
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.exceptions.SerdeException
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Unroll

import java.nio.charset.StandardCharsets

class Utf8DirectJsonCodecSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run(["micronaut.serde.serialization.inclusion": "ALWAYS"])

    @Shared
    JacksonJsonMapper mapper = context.getBean(JacksonJsonMapper)

    @Unroll
    void "direct UTF-8 encoder and decoder round-trip strings across SWAR boundaries: #label"() {
        given:
        def payload = new StringHolder(value: input)

        when:
        byte[] bytes = mapper.writeValueAsBytes(Argument.of(StringHolder), payload)
        String viaString = mapper.writeValueAsString(Argument.of(StringHolder), payload)
        StringHolder decoded = mapper.readValue(bytes, Argument.of(StringHolder))

        then:
        new String(bytes, StandardCharsets.UTF_8) == viaString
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
        byte[] withUtf8Bom = new byte[utf8Bom.length + body.length]
        System.arraycopy(utf8Bom, 0, withUtf8Bom, 0, utf8Bom.length)
        System.arraycopy(body, 0, withUtf8Bom, utf8Bom.length, body.length)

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

    void "RandomAccess ArrayList and non-RandomAccess LinkedList serialize identically with null elements"() {
        given:
        List<String> arrayList = new ArrayList<>(["a", null, "b", "c"])
        List<String> linkedList = new LinkedList<>(arrayList)
        List<StringHolder> beanArrayList = new ArrayList<>([new StringHolder(value: "x"), null, new StringHolder(value: "y")])
        List<StringHolder> beanLinkedList = new LinkedList<>(beanArrayList)

        expect:
        mapper.writeValueAsBytes(Argument.listOf(String), arrayList) ==
            mapper.writeValueAsBytes(Argument.listOf(String), linkedList)
        mapper.writeValueAsBytes(Argument.listOf(StringHolder), beanArrayList) ==
            mapper.writeValueAsBytes(Argument.listOf(StringHolder), beanLinkedList)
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
