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
package io.micronaut.serde.csv

import io.micronaut.core.type.Argument
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Header
import io.micronaut.http.annotation.Post
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.codec.CodecException
import io.micronaut.serde.csv.body.CsvMessageHandler
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

@MicronautTest
abstract class AbstractCsvMessageHandlerSpec extends Specification {

    @Inject
    CsvObjectMapper csvObjectMapper

    @Inject
    @Client("/")
    HttpClient client

    @Controller("/csv")
    static class CsvController {

        @Post(uri = "/echo", consumes = MediaType.TEXT_CSV, produces = MediaType.TEXT_CSV)
        Person echo(@Body Person person) {
            return person
        }

        @Post(uri = "/content-type", consumes = MediaType.TEXT_CSV, produces = MediaType.TEXT_CSV)
        byte[] contentType(@Body byte[] body, @Header("content-type") String contentType) {
            return (contentType + ":" + new String(body, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8)
        }

        @Post(uri = "/echo-list", consumes = MediaType.TEXT_CSV, produces = MediaType.TEXT_CSV)
        Iterable<CsvPersonList> echoList(@Body List<CsvPersonList> people) {
            return people
        }

        @Post(uri = "/write", consumes = MediaType.TEXT_CSV, produces = MediaType.TEXT_CSV)
        List write(@Body List data) {
            return data
        }

        @Post(uri = "/write-list", consumes = MediaType.TEXT_CSV, produces = MediaType.TEXT_CSV)
        List<CsvPersonList> writeList(@Body List<CsvPersonList> people) {
            return people
        }
    }

    private CsvMessageHandler<Object> createCodec() {
        new CsvMessageHandler<>(csvObjectMapper)
    }

    void "read with iterable type"() {
        when:
        def codec = createCodec()
        def input = new ByteArrayInputStream("name,age\nAlice,30".getBytes())
        def type = (Argument<Object>) (Argument<?>) Argument.of(List, Map)
        def result = codec.read(type, new MediaType("text/csv"), null, input)

        then:
        result instanceof List
        result.size() == 1
        result[0]["name"] == "Alice"
        result[0]["age"] == "30"
    }

    void "read with set type"() {
        when:
        def codec = createCodec()
        def input = new ByteArrayInputStream("name,age\nAlice,30".getBytes())
        def type = (Argument<Object>) (Argument<?>) Argument.of(Set, Map)
        def result = codec.read(type, new MediaType("text/csv"), null, input)
        def entry = result.iterator().next()

        then:
        result instanceof LinkedHashSet
        result.size() == 1
        entry["name"] == "Alice"
        entry["age"] == "30"
    }

    void "unsupported collection types are not readable"() {
        when:
        def codec = createCodec()
        def list = (Argument<Object>) (Argument<?>) Argument.of(List, String)
        def sortedSet = (Argument<Object>) (Argument<?>) Argument.of(SortedSet, String)

        then:
        codec.isReadable(list, new MediaType("text/csv"))
        !codec.isReadable(sortedSet, new MediaType("text/csv"))
    }

    void "write to output stream"() {
        when:
        def codec = createCodec()
        def output = new ByteArrayOutputStream()
        def type = Argument.of(ArrayList, Person)
        def data = [
            new Person("Alice", 30),
            new Person("Bob", 25),
        ]
        codec.writeTo(type, new MediaType("text/csv"), data, null, output)
        def result = output.toString(StandardCharsets.UTF_8)

        then:
        // Person has no @CsvFormat(header=PRESENT), so no header row is emitted.
        result == "Alice,30\nBob,25\n"
    }

    void "write single iterable-backed bean is not treated as a list"() {
        when:
        def codec = createCodec()
        def output = new ByteArrayOutputStream()
        def type = Argument.of(CsvIterablePerson)
        def person = new CsvIterablePerson("Alice", 30)
        codec.writeTo(type, new MediaType("text/csv"), person, null, output)
        def result = output.toString(StandardCharsets.UTF_8)

        then:
        // One row for the bean (name, age columns), not one row per iterated element.
        result == "name,age\nAlice,30\n"
    }

    void "read single iterable-backed bean is not treated as a list"() {
        when:
        def codec = createCodec()
        def input = new ByteArrayInputStream("name,age\nAlice,30".getBytes())
        def type = Argument.of(CsvIterablePerson)
        def result = codec.read(type, new MediaType("text/csv"), null, input)

        then:
        result instanceof CsvIterablePerson
        result.name == "Alice"
        result.age == 30
    }

    void "iterable-backed bean is readable as a single bean and as a collection"() {
        when:
        def codec = createCodec()
        def beanType = Argument.of(CsvIterablePerson)
        def listType = Argument.of(List, CsvIterablePerson)
        def iterableType = Argument.of(Iterable, CsvIterablePerson)

        then:
        codec.isReadable(beanType, new MediaType("text/csv"))
        codec.isReadable(listType, new MediaType("text/csv"))
        codec.isReadable(iterableType, new MediaType("text/csv"))
    }

    void "write to with null output stream"() {
        when:
        def codec = createCodec()
        def type = (Argument<Object>) (Argument<?>) Argument.of(String)
        codec.writeTo(type, new MediaType("text/csv"), "single", null, null as OutputStream)

        then:
        noExceptionThrown()
    }

    void "write to with null type"() {
        when:
        def codec = createCodec()
        def output = new ByteArrayOutputStream()
        def type = Argument.of(Person)
        codec.writeTo(type, new MediaType("text/csv"), new Person("Alice", 30), null, output)
        def result = output.toString(Charset.forName("UTF-8"))

        then:
        // Person has no @CsvFormat(header=PRESENT), so no header row is emitted.
        result == "Alice,30\n"
    }

    def "post and echo honors content-type charset"() {
        given:
        // Header row names match the Person bean properties. Build the request bytes as
        // ISO-8859-1 so 'é' is a single byte 0xE9 (two bytes 0xC3 0xA9 in UTF-8).
        def csv = "name,age\nZoé,42\n"
        def requestBytes = csv.getBytes(StandardCharsets.ISO_8859_1)

        when:
        def exchange = client.toBlocking().exchange(
                HttpRequest.POST("/csv/echo", requestBytes)
                        .contentType(new MediaType("text/csv", [charset: "ISO-8859-1"]))
                        .accept(new MediaType("text/csv", [charset: "ISO-8859-1"])),
                byte[]
        )

        then:
        exchange.status() == HttpStatus.OK
        def body = exchange.body()
        body != null
        // The server decoded the request using the charset from the content-type header and
        // encoded the response using the same charset. 'é' is 0xE9 in ISO-8859-1.
        new String(body, StandardCharsets.ISO_8859_1) == "Zoé,42\n"
        body.any { b -> b == (byte) 0xE9 }
    }

    def "request and response charsets are resolved independently"() {
        given:
        // The request is ISO-8859-1 ('é' is 0xE9) while the response is UTF-8 ('é' is 0xC3 0xA9).
        def csv = "name,age\nZoé,42\n"
        def requestBytes = csv.getBytes(StandardCharsets.ISO_8859_1)

        when:
        def exchange = client.toBlocking().exchange(
                HttpRequest.POST("/csv/echo", requestBytes)
                        .contentType(new MediaType("text/csv", [charset: "ISO-8859-1"]))
                        .accept(new MediaType("text/csv", [charset: "UTF-8"])),
                byte[]
        )

        then:
        exchange.status() == HttpStatus.OK
        def body = exchange.body()
        body != null
        new String(body, StandardCharsets.UTF_8) == "Zoé,42\n"
        body != "Zoé,42\n".getBytes(StandardCharsets.ISO_8859_1)
    }

    def "server generates content type header on csv response"() {
        given:
        def csv = "name,age\nAlice,30\n"

        when:
        def exchange = client.toBlocking().exchange(
                HttpRequest.POST("/csv/echo", csv.getBytes(StandardCharsets.UTF_8))
                        .contentType(MediaType.TEXT_CSV)
                        .accept(MediaType.TEXT_CSV),
                byte[]
        )

        then:
        exchange.status() == HttpStatus.OK
        exchange.contentType.isPresent()
        exchange.contentType.get().toString().startsWith(MediaType.TEXT_CSV)
        new String(exchange.body(), StandardCharsets.UTF_8).contains("Alice")
    }

    def "client generates content type header on csv request body"() {
        given:
        def person = new Person("Bob", 25)

        when:
        def result = new String(client.toBlocking().retrieve(
                HttpRequest.POST("/csv/content-type", person)
                        .contentType(MediaType.TEXT_CSV),
                byte[]
        ), StandardCharsets.UTF_8)

        then:
        // CsvMessageHandler encoded the Person body and the request carried the CSV content type.
        result.startsWith(MediaType.TEXT_CSV + ":")
        result.contains("Bob")
        result.contains("25")
    }

    void "read list of csv-annotated pojos preserves type arguments"() {
        when:
        def codec = createCodec()
        def csv = "name,age,email\nAlice,30,alice@example.com\nBob,25,bob@example.com\n"
        def input = new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))
        def type = Argument.of(List, CsvPersonList)
        def result = codec.read(type, new MediaType("text/csv"), null, input)

        then:
        result instanceof List
        result.size() == 2
        result[0] instanceof CsvPersonList
        result[0].name == "Alice"
        result[0].age == 30
        result[0].email == "alice@example.com"
        result[1] instanceof CsvPersonList
        result[1].name == "Bob"
        result[1].age == 25
        result[1].email == "bob@example.com"
    }

    void "read set of csv-annotated pojos preserves type arguments"() {
        when:
        def codec = createCodec()
        def csv = "name,age,email\nAlice,30,alice@example.com\nBob,25,bob@example.com\n"
        def input = new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))
        def type = Argument.of(Set, CsvPersonList)
        def result = codec.read(type, new MediaType("text/csv"), null, input)

        then:
        result instanceof LinkedHashSet
        result.size() == 2
        result.iterator().next() instanceof CsvPersonList
    }

    void "write list of csv-annotated pojos writes header and rows"() {
        when:
        def codec = createCodec()
        def output = new ByteArrayOutputStream()
        def type = Argument.of(List, CsvPersonList)
        def data = [
            new CsvPersonList("Alice", 30, "alice@example.com"),
            new CsvPersonList("Bob", 25, "bob@example.com")
        ]
        codec.writeTo(type, new MediaType("text/csv"), data, null, output)
        def result = output.toString(StandardCharsets.UTF_8)

        then:
        result.contains("name,age,email")
        result.contains("Alice,30,alice@example.com")
        result.contains("Bob,25,bob@example.com")
    }

    void "write set of csv-annotated pojos writes header and rows"() {
        when:
        def codec = createCodec()
        def output = new ByteArrayOutputStream()
        def type = Argument.of(Set, CsvPersonList)
        def data = new LinkedHashSet<CsvPersonList>()
        data.add(new CsvPersonList("Alice", 30, "alice@example.com"))
        data.add(new CsvPersonList("Bob", 25, "bob@example.com"))
        codec.writeTo(type, new MediaType("text/csv"), data, null, output)
        def result = output.toString(StandardCharsets.UTF_8)

        then:
        result.contains("name,age,email")
        result.contains("Alice,30,alice@example.com")
        result.contains("Bob,25,bob@example.com")
    }

    void "read list of csv-annotated pojos via http client"() {
        when:
        def csv = "name,age,email\nAlice,30,alice@example.com\nBob,25,bob@example.com\n"
        def request = HttpRequest.POST("/csv/echo-list", csv.getBytes(StandardCharsets.UTF_8))
                .contentType(MediaType.TEXT_CSV)
                .accept(MediaType.TEXT_CSV)
        def exchange = client.toBlocking().exchange(request, Argument.of(List, CsvPersonList))

        then:
        exchange.status() == HttpStatus.OK
        def body = exchange.body()
        body instanceof List
        body.size() == 2
        body[0] instanceof CsvPersonList
        body[0].name == "Alice"
        body[0].email == "alice@example.com"
        body[1].name == "Bob"
    }

    void "write list of csv-annotated pojos via http client"() {
        when:
        def data = [
            new CsvPersonList("Alice", 30, "alice@example.com"),
            new CsvPersonList("Bob", 25, "bob@example.com")
        ]
        def baos = new ByteArrayOutputStream()
        csvObjectMapper.writeValues(baos, StandardCharsets.UTF_8, Argument.of(CsvPersonList), data)
        def request = HttpRequest.POST("/csv/write-list", baos.toByteArray())
                .contentType(MediaType.TEXT_CSV)
                .accept(MediaType.TEXT_CSV)
        def exchange = client.toBlocking().exchange(request, String)

        then:
        exchange.status() == HttpStatus.OK
        def body = exchange.body()
        body.contains("name,age,email")
        body.contains("Alice,30,alice@example.com")
        body.contains("Bob,25,bob@example.com")
    }

    void "maps with a format on the type argument round trip over http"() {
        when:
        def body = client.toBlocking().retrieve(
                HttpRequest.POST("/csv-maps/echo", "name,id\nAlice,1\nBob,2\n")
                        .contentType(MediaType.TEXT_CSV)
                        .accept(MediaType.TEXT_CSV),
                String)

        then:
        body == "id,name\n1,Alice\n2,Bob\n"
    }

    void "polymorphic lists round trip over http"() {
        given:
        def csv = csvObjectMapper.writeToString(Argument.of(CsvShape), [new CsvShapeCircle("c", 3)])

        when:
        def body = client.toBlocking().retrieve(
                HttpRequest.POST("/csv-maps/shapes", csv)
                        .contentType(MediaType.TEXT_CSV)
                        .accept(MediaType.TEXT_CSV),
                String)

        then:
        csv.contains("outer_radius")
        body == csv
    }

    void "write a single map"() {
        given:
        def output = new ByteArrayOutputStream()
        def type = (Argument<Object>) (Argument<?>) Argument.mapOf(String, String)

        when:
        createCodec().writeTo(type, new MediaType("text/csv"), [name: "Alice", age: "30"], null, output)

        then:
        output.toString(StandardCharsets.UTF_8).contains("Alice,30")
    }

    void "a list of #elementType.simpleName without column information is rejected"() {
        given:
        def output = new ByteArrayOutputStream()
        def type = (Argument<Object>) (Argument<?>) Argument.listOf(elementType)

        when:
        createCodec().writeTo(type, new MediaType("text/csv"), [value], null, output)

        then:
        def e = thrown(CodecException)
        e.message.contains(message)
        output.size() == 0

        where:
        elementType | value           || message
        Map         | [name: "Alice"] || "Cannot write CSV list of maps without @CsvFormat(columns=...)"
        String      | "Alice"         || "Cannot write CSV list without column information"
        Object      | "Alice"         || "Cannot write CSV list without column information"
    }
}
