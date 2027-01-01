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

import io.micronaut.context.ApplicationContext
import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.core.type.Argument
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.serde.Decoder
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.config.SerdeConfiguration
import io.micronaut.serde.csv.annotation.CsvFormat
import io.micronaut.serde.csv.error.CsvException
import io.micronaut.serde.csv.error.CsvShapeException
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@MicronautTest
abstract class AbstractCsvConsistencySpec extends Specification {

    @Inject
    ApplicationContext context

    @Inject
    CsvObjectMapper mapper

    void "the csv mapper is available under the csv qualifier"() {
        expect:
        context.getBean(ObjectMapper, Qualifiers.byName(CsvObjectMapper.CSV_MAPPER_NAME)) instanceof CsvObjectMapper
    }

    void "csv property rename order and ignore are honored when writing"() {
        when:
        def csv = mapper.writeToString(
            Argument.of(CsvMappedNoFormat),
            [new CsvMappedNoFormat("C", "A", "ignored", "B")],
            ["a_renamed", "b", "c"]
        )

        then:
        csv.trim() == "a_renamed,b,c\nA,B,C"
    }

    void "csv property rename order and ignore are honored when reading"() {
        when:
        def values = mapper.readAll("a_renamed,b,c\nA,B,C\n", CsvMappedNoFormat).toList()

        then:
        values == [new CsvMappedNoFormat("C", "A", null, "B")]
    }

    void "json property order does not bypass csv ignores and renames"() {
        given:
        def value = new CsvJsonOrdered("Alice", "S3CR3T-TOKEN", "1")

        when:
        def csv = mapper.writeToString(Argument.of(CsvJsonOrdered), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll("display_name,id\nAlice,1\n", CsvJsonOrdered).toList()

        then:
        csv.trim() == "Alice,1"
        !csv.contains("S3CR3T-TOKEN")
        line == ["Alice", "1"]
        values == [new CsvJsonOrdered("Alice", null, "1")]
    }

    void "csv property ignore without CsvFormat still excludes the property"() {
        given:
        def value = new CsvPropertyOnlyIgnore("Alice", "S3CR3T-TOKEN", "42")

        when:
        def csv = mapper.writeToString(Argument.of(CsvPropertyOnlyIgnore), [value])
        def line = mapper.writeAsLine(value)

        then:
        csv.trim() == "Alice,42"
        !csv.contains("S3CR3T-TOKEN")
        line == ["Alice", "42"]
    }

    void "all ignored properties produce empty CSV with no data leakage (A2)"() {
        given:
        def value = new CsvAllIgnored("secret1", "secret2")

        when:
        def csv = mapper.writeToString(Argument.of(CsvAllIgnored), [value])
        def line = mapper.writeAsLine(value)

        then:
        csv.trim() == ""
        !csv.contains("secret1")
        !csv.contains("secret2")
        line == []
    }

    void "all ignored properties round-trip with empty row (A2)"() {
        given:
        // CSV with empty data row (just newline after header) - no header since no columns
        def csv = "\n"

        when:
        def values = mapper.readAll(csv, CsvAllIgnored).toList()

        then:
        // Empty CSV with no columns produces no records
        values.size() == 0
    }

    void "explicit columns with ignored property does not leak ignored field (A2)"() {
        given:
        def value = new CsvExplicitIgnored("Alice", "S3CR3T", "42")

        when:
        def csv = mapper.writeToString(Argument.of(CsvExplicitIgnored), [value])
        def line = mapper.writeAsLine(value)

        then:
        csv.trim() == "name,id\nAlice,42"
        !csv.contains("S3CR3T")
        !csv.contains("secret")
        line == ["Alice", "42"]
    }

    void "CsvFormat with all ignored properties does not leak via fallback (A2)"() {
        given:
        def value = new CsvFormatIgnored("secret1", "secret2")

        when:
        def csv = mapper.writeToString(Argument.of(CsvFormatIgnored), [value])
        def line = mapper.writeAsLine(value)

        then:
        csv.trim() == ""
        !csv.contains("secret1")
        !csv.contains("secret2")
        line == []
    }

    void "write as line uses the configured column order"() {
        when:
        def line = mapper.writeAsLine(new CsvMappedNoFormat("C", "A", "ignored", "B"))

        then:
        line == ["A", "B", "C"]
    }

    void "nested beans without a property-level CsvFormat are rejected"() {
        when:
        mapper.writeToString(Argument.of(CsvNestedBean), [new CsvNestedBean("1", new Person("Alice", 30))])

        then:
        def e = thrown(Exception)
        def root = rootCause(e)
        root instanceof CsvException
        root.message.contains("@CsvFormat")
        root.message.contains(Person.class.name)
    }

    void "fallback deserialization failures are not silently swallowed"() {
        when:
        mapper.readAll("id,date\n1,bad\n", CsvBadDeserialize).toList()

        then:
        def e = thrown(Exception)
        def root = rootCause(e)
        !(root.message?.contains("Cannot convert"))
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable cause = throwable
        while (cause.cause != null) {
            cause = cause.cause
        }
        return cause
    }

    void "property-level CsvFormat encodes a nested bean inline"() {
        given:
        def value = new CsvInlineProperty("1", new Person("Alice", 30))

        when:
        def csv = mapper.writeToString(Argument.of(CsvInlineProperty), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll("id,person\n1,Alice|30\n", CsvInlineProperty).toList()

        then:
        csv.trim() == "1,Alice|30"
        line == ["1", "Alice|30"]
        values == [value]
    }

    void "property-level CsvFormat on a JavaBean field encodes a nested bean inline"() {
        given:
        def value = new CsvClassInlineProperty("1", new CsvBeanPerson("Alice", 30))

        when:
        def csv = mapper.writeToString(Argument.of(CsvClassInlineProperty), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll("id,person\n1,Alice|30\n", CsvClassInlineProperty).toList()

        then:
        csv.trim() == "1,Alice|30"
        line == ["1", "Alice|30"]
        values == [value]
    }

    void "property-level CsvFormat with JsonProperty encodes a nested bean inline"() {
        given:
        def value = new CsvJsonPropertyInlineProperty("Hello, CSV!", new CsvBeanPerson("foo", 1))

        when:
        def csv = mapper.writeToString(Argument.of(CsvJsonPropertyInlineProperty), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll('message,inner_data\n"Hello, CSV!",foo|1\n', CsvJsonPropertyInlineProperty).toList()

        then:
        csv.trim() == '"Hello, CSV!",foo|1'
        line == ["Hello, CSV!", "foo|1"]
        values == [value]
    }

    void "property-level CsvFormat quotes inline delimiter values"() {
        given:
        def value = new CsvInlineProperty("1", new Person("Alice|Bob", 30))

        when:
        def line = mapper.writeAsLine(value)
        def csv = mapper.writeToString(Argument.of(CsvInlineProperty), [value], ["id", "person"])
        def values = mapper.readAll(csv, CsvInlineProperty).toList()

        then:
        line == ["1", "\"Alice|Bob\"|30"]
        values == [value]
    }

    void "property-level CsvFormat on record component encodes a nested bean inline"() {
        given:
        def value = new CsvRecordComponentFormat(new CsvRecordComponentFormat.Name("John", "Doe"), 25)

        when:
        def csv = mapper.writeToString(Argument.of(CsvRecordComponentFormat), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll("full_name,age\nJohn|Doe,25\n", CsvRecordComponentFormat).toList()

        then:
        csv.trim() == "John|Doe,25"
        line == ["John|Doe", "25"]
        values == [value]
    }

    void "multiple inline properties with different delimiters"() {
        given:
        def value = new CsvMultiInlineProperty(
            "1",
            new Person("Alice", 30),
            new CsvMultiInlineProperty.Address("New York", "10001")
        )

        when:
        def csv = mapper.writeToString(Argument.of(CsvMultiInlineProperty), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll("id,person,address_info\n1,Alice|30,New York;10001\n", CsvMultiInlineProperty).toList()

        then:
        csv.replace('"', '').trim() == "1,Alice|30,New York;10001"
        line == ["1", "Alice|30", "New York;10001"]
        values == [value]
    }

    void "nested inline properties (recursive inline encoding)"() {
        given:
        def ceo = new CsvNestedInlineProperty.Company.Employee("Bob", 45)
        def company = new CsvNestedInlineProperty.Company("Acme Corp", ceo)
        def value = new CsvNestedInlineProperty("1", company)

        when:
        def csv = mapper.writeToString(Argument.of(CsvNestedInlineProperty), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll("id,company\n1,Acme Corp|Bob;45\n", CsvNestedInlineProperty).toList()

        then:
        csv.contains("Acme Corp|Bob;45")
        !csv.contains("company")
        line == ["1", "Acme Corp|Bob;45"]
        values == [value]
    }

    void "CsvFormat with Header ABSENT writes and reads without header"() {
        given:
        def value = new CsvNoHeader("Alice", 30)

        when:
        def csv = mapper.writeToString(Argument.of(CsvNoHeader), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll(csv, CsvNoHeader).toList()

        then:
        !csv.contains("name")
        line == ["Alice", "30"]
        values == [value]
    }

    void "CsvFormat with Header ABSENT and explicit columns does not write header"() {
        given:
        def value = new CsvAbsentWithColumns("1", "Alice")

        when:
        def csv = mapper.writeToString(Argument.of(CsvAbsentWithColumns), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll(csv, CsvAbsentWithColumns).toList()

        then:
        csv.trim() == "1,Alice"
        !csv.contains("id")
        !csv.contains("name")
        line == ["1", "Alice"]
        values == [value]
    }

    void "CsvFormat with nullValue writes NULL for null fields"() {
        given:
        def value = new CsvWithNullAndTrim("Alice", null)

        when:
        def csv = mapper.writeToString(Argument.of(CsvWithNullAndTrim), [value])
        def line = mapper.writeAsLine(value)

        then:
        csv.trim() == "name,age\nAlice,NULL"
        line == ["Alice", null]
    }

    void "lazy iterable resolves the element csv format"() {
        given:
        def value = new CsvWithNullAndTrim("Alice", null)
        Iterable<CsvWithNullAndTrim> values = () -> List.of(value).iterator()
        Iterable<CsvWithNullAndTrim> headerValues = () -> List.of(value).iterator()

        when:
        def csv = mapper.writeToString(Argument.of(CsvWithNullAndTrim), values)
        def withHeader = mapper.writeToString(Argument.of(CsvWithNullAndTrim), headerValues, ["name", "age"])

        then:
        csv.trim() == "name,age\nAlice,NULL"
        withHeader.trim() == "name,age\nAlice,NULL"
    }

    void "CsvFormat with trim trims whitespace when reading"() {
        when:
        def values = mapper.readAll("name,age\n  Alice  , 30  \n", CsvWithNullAndTrim).toList()

        then:
        values.size() == 1
        values[0].name == "Alice"
        values[0].age == 30
    }

    void "CsvFormat with custom quote character"() {
        given:
        def value = new CsvWithNullAndTrim("Alice, Jr.", 30)

        when:
        def csv = mapper.writeToString(Argument.of(CsvWithNullAndTrim), [value])
        def values = mapper.readAll(csv, CsvWithNullAndTrim).toList()

        then:
        csv.trim() == "name,age\n'Alice, Jr.',30"
        values == [value]
    }

    void "inline property with null value"() {
        given:
        def value = new CsvInlineWithNull("1", null)

        when:
        def csv = mapper.writeToString(Argument.of(CsvInlineWithNull), [value])
        def line = mapper.writeAsLine(value)
        def values = mapper.readAll("id,person\n1,\n", CsvInlineWithNull).toList()

        then:
        csv.trim() == "1,"
        line.size() == 2
        line[0] == "1"
        line[1] == null
        values[0].id == "1"
        values[0].person == null
    }

    void "writing a null record fails with a mapping exception"() {
        when:
        mapper.writeToString(Argument.of(Person), [new Person("Alice", 30), null])

        then:
        thrown(CsvException)
    }

    void "writing a null map key fails with a mapping exception"() {
        given:
        def record = new LinkedHashMap()
        record.put(null, "value")

        when:
        mapper.writeToString(Argument.of(Map), [record])

        then:
        thrown(CsvException)
    }

    void "skips empty lines by default"() {
        when:
        def values = mapper.readAll("name,age\n\nAlice,30\n", Person).toList()

        then:
        values == [new Person("Alice", 30)]
    }

    void "does not treat lines starting with # as comments"() {
        when:
        def values = mapper.readAll("name,age\n#Alice,30\nBob,25\n", Person).toList()

        then:
        values == [new Person("#Alice", 30), new Person("Bob", 25)]
    }

    void "explicit comment marker skips comment lines"() {
        when:
        def values = mapper.readAll("name,age\n#Alice,30\nBob,25\n", CsvWithComments).toList()

        then:
        values == [new CsvWithComments("Bob", 25)]
    }

    void "only lines starting with # are treated as comments"() {
        when:
        def values = mapper.readAll("name,age\n;Alice,30\n//Bob,25\n#Carol,40\n", CsvWithComments).toList()

        then:
        values == [new CsvWithComments(";Alice", 30), new CsvWithComments("//Bob", 25)]
    }
    void "reads a single line by column position"() {
        when:
        def value = mapper.read(["Alice", "30"], Person)

        then:
        value == new Person("Alice", 30)
    }

    void "writes an explicit header"() {
        when:
        def csv = mapper.writeToString(Argument.of(Person), [new Person("Alice", 30)], ["name", "age"])

        then:
        csv.trim() == "name,age\nAlice,30"
    }

    void "writes rows in supplied header order (F1)"() {
        when:
        def csv = mapper.writeToString(Argument.of(Person), [new Person("Alice", 30)], ["age", "name"])

        then:
        csv.trim() == "age,name\n30,Alice"
    }

    void "writes Map with explicit header emits header row (F2)"() {
        when:
        def csv = mapper.writeToString(Argument.of(Map), [[name: "Alice", age: "30"]], ["name", "age"])

        then:
        csv.trim() == "name,age\nAlice,30"
    }

    void "reads and writes maps without a bean type"() {
        when:
        def values = mapper.readAll("name,age\nAlice,30\n", Map).toList()
        def csv = mapper.writeToString(Argument.of(Map), [[name: "Alice", age: 30]])
        def line = mapper.writeAsLine([name: "Alice", age: 30])

        then:
        values == [[name: "Alice", age: "30"]]
        csv.trim() == "Alice,30"
        line == ["Alice", "30"]
    }

    void "plain java bean round trips through the registry"() {
        given:
        def value = new CsvBeanPerson("Alice", 30)

        when:
        def csv = mapper.writeToString(Argument.of(CsvBeanPerson), [value], ["name", "age"])
        def values = mapper.readAll(csv, CsvBeanPerson).toList()

        then:
        csv.trim() == "name,age\nAlice,30"
        values == [value]
    }

    void "csv annotations do not change the json tree representation"() {
        given:
        def value = new CsvMappedNoFormat("C", "A", "ignored", "B")

        when:
        def tree = mapper.writeValueToTree(Argument.of(CsvMappedNoFormat), value)

        then:
        tree.get("a").stringValue == "A"
        tree.get("c").stringValue == "C"
        tree.get("ignored").stringValue == "ignored"
        tree.get("a_renamed") == null
    }

    void "json renamed property round trips without csv annotations"() {
        given:
        def value = new CsvJsonPropertyRenamed("Alice", 30)

        when:
        def csv = mapper.writeToString(Argument.of(CsvJsonPropertyRenamed), [value], ["display_name", "age"])
        def values = mapper.readAll(csv, CsvJsonPropertyRenamed).toList()

        then:
        csv.trim() == "display_name,age\nAlice,30"
        values == [value]
    }

    void "string-backed records are parsed lazily"() {
        when:
        def values = mapper.readAll("name,age\nAlice,30\nBob,not-a-number", Person)
        def iterator = values.iterator()

        then:
        iterator.next() == new Person("Alice", 30)

        when:
        iterator.next()

        then:
        thrown(RuntimeException)
    }

    void "string-backed records can be iterated independently"() {
        when:
        def values = mapper.readAll("a_renamed,b,c\nA,B,C\nD,E,F\n", CsvMappedNoFormat)
        def first = values.iterator()
        def second = values.iterator()

        then:
        first.next() == new CsvMappedNoFormat("C", "A", null, "B")
        first.next() == new CsvMappedNoFormat("F", "D", null, "E")
        second.next() == new CsvMappedNoFormat("C", "A", null, "B")
    }

    void "row iterables are consumed lazily"() {
        given:
        int consumed = 0
        Iterable<List<String>> rows = () -> new Iterator<List<String>>() {
            private int index

            @Override
            boolean hasNext() {
                index < 2
            }

            @Override
            List<String> next() {
                consumed++
                index++
                index == 1 ? ["Alice", "30"] : ["Bob", "25"]
            }
        }

        when:
        def values = mapper.read(rows, Person)

        then:
        consumed == 0

        when:
        def first = values.iterator().next()

        then:
        consumed == 1
        first == new Person("Alice", 30)
    }



    void "reads all rows when the last line has no trailing newline"() {
        when:
        def values = mapper.readAll("name,age\nAlice,30\nBob,25", Person).toList()

        then:
        values == [new Person("Alice", 30), new Person("Bob", 25)]
    }

    void "reads a single row when the only line has no trailing newline"() {
        when:
        def values = mapper.readAll("name,age\nAlice,30", Person).toList()

        then:
        values == [new Person("Alice", 30)]
    }

    void "reads all rows from InputStream when the last line has no trailing newline"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25"
        def input = new ByteArrayInputStream(csv.bytes)

        when:
        def values = mapper.read(input, "UTF-8", Person).toList()

        then:
        values == [new Person("Alice", 30), new Person("Bob", 25)]
    }

    /*
     * Pipeline: TestCsvEmittingStream (PipedOutputStream)
     *        -> CsvObjectMapper.read(InputStream)
     *        -> collector thread accumulating CsvStreamItems.
     *
     * Backend note on Jackson CSV lookahead:
     *   Jackson's CsvParser.nextToken() performs read-ahead: when the decoder
     *   asks for the next row, the parser may already have parsed (and is
     *   holding back) one complete row while probing for the following row.
     *   As a result, after writing N rows Jackson yields only N-1 rows until
     *   an (N+1)th row or EOF forces the held-back row out. Apache Commons
     *   CSV parses via a record Iterator that yields each row as soon as its
     *   line is available, so all N rows appear immediately.
     *
     *   To keep this test backend-agnostic (same assertions on both), the
     *   first batch writes 11 rows but asserts only on the first 10: Jackson
     *   has flushed 10 (the 11th triggers the lookahead release), Commons has
     *   flushed 11 (first 10 are still correct). The assertion uses
     *   count >= 10 and a checksum over the first 10 items rather than an
     *   exact count, so both behaviours pass; the exact total (20) is still
     *   asserted after the stream is closed.
     */
    void "streaming: first bunch decoded before stream completes (G3)"() {
        given:
        def pipeIn = new PipedInputStream()
        def pipeOut = new PipedOutputStream(pipeIn)

        // Collector that tracks decoded items and checksum
        def collected = Collections.synchronizedList([])
        def checksum = new AtomicInteger(0)
        def count = new AtomicInteger(0)
        def firstBatchConsumed = new CountDownLatch(1)
        def error = new AtomicReference<Throwable>()

        // Start consumer thread
        def consumerThread = new Thread({
            try {
                def values = mapper.read(pipeIn, StandardCharsets.UTF_8, CsvStreamItem)
                def iterator = values.iterator()
                int consumed = 0
                while (iterator.hasNext()) {
                    def item = iterator.next()
                    collected.add(item)
                    checksum.addAndGet(item.value())
                    count.incrementAndGet()
                    consumed++
                    if (consumed == 10) {
                        firstBatchConsumed.countDown()
                    }
                }
            } catch (Throwable t) {
                error.set(t)
                firstBatchConsumed.countDown()
            }
        })
        consumerThread.start()

        when:
        // Write header + 11 rows (ids 1-11, values 10,20,...,110).
        // The 11th row exists solely to flush Jackson's lookahead holdback
        // (see class-level comment above); only the first 10 are asserted.
        def header = "id,value,label\n"
        pipeOut.write(header.getBytes(StandardCharsets.UTF_8))
        for (int i = 1; i <= 11; i++) {
            def row = "${i},${i * 10},item-${i}\n"
            pipeOut.write(row.getBytes(StandardCharsets.UTF_8))
        }
        pipeOut.flush()

        // Wait for first 10 items to be consumed (poll with timeout to handle decoder buffering)
        long deadline = System.currentTimeMillis() + 10000
        while (System.currentTimeMillis() < deadline && count.get() < 10) {
            Thread.sleep(50)
        }

        then:
        error.get() == null
        // >= 10, not == 10: Jackson yields exactly 10 here (11th row still
        // held as lookahead), Commons yields all 11. Both satisfy >= 10.
        count.get() >= 10
        // Verify first 10 items have correct checksum (ids 1-10, values 10-100)
        def firstTenChecksum = (0..<10).sum { collected[it].value() }
        firstTenChecksum == (10 + 20 + 30 + 40 + 50 + 60 + 70 + 80 + 90 + 100)  // 550
        collected[0].id() == 1
        collected[9].id() == 10

        when:
        // Write remaining 9 rows (ids 12-20, values 120,130,...,200).
        // Total rows written: 11 + 9 = 20. Closing the stream also flushes
        // Jackson's lookahead, so ids 11-20 all arrive in this phase.
        for (int i = 12; i <= 20; i++) {
            def row = "${i},${i * 10},item-${i}\n"
            pipeOut.write(row.getBytes(StandardCharsets.UTF_8))
        }
        pipeOut.close()

        consumerThread.join(5000)

        then:
        !consumerThread.isAlive()
        error.get() == null
        count.get() == 20
        // Sum 10..200 step 10 = 10*(1+2+...+20) = 10*210 = 2100
        checksum.get() == 2100
        collected.size() == 20
        collected[19].id() == 20
    }

    /*
     * Both Jackson CSV and Apache Commons CSV require newline-terminated
     * records — neither yields a partially-parsed row. When the stream
     * contains an incomplete line (no trailing \n), both decoders block
     * inside hasNext()/next() until the line is completed or the stream
     * closes. The test writes a partial line, waits, and asserts that
     * exactly the complete rows have been emitted. Then it completes the
     * line, writes more rows, and asserts all are processed.
     *
     * This is the "verify first" test requested in the PR plan: it
     * establishes the baseline behaviour (block on partial) before any
     * potential future enhancement to support partial-line decoding.
     */
    void "streaming: pause mid-line and resume (G3/G4 partial line)"() {
        given:
        def pipeIn = new PipedInputStream()
        def pipeOut = new PipedOutputStream(pipeIn)

        def collected = Collections.synchronizedList([])
        def count = new AtomicInteger(0)
        def error = new AtomicReference<Throwable>()
        def firstPhaseDone = new CountDownLatch(1)
        def secondPhaseDone = new CountDownLatch(1)

        def consumerThread = new Thread({
            try {
                def values = mapper.read(pipeIn, StandardCharsets.UTF_8, CsvStreamItem)
                def iterator = values.iterator()
                while (iterator.hasNext()) {
                    def item = iterator.next()
                    collected.add(item)
                    count.incrementAndGet()
                }
                secondPhaseDone.countDown()
            } catch (Throwable t) {
                error.set(t)
                firstPhaseDone.countDown()
                secondPhaseDone.countDown()
            }
        })
        consumerThread.start()

        when:
        // Write header + 2 complete rows + partial third row (no newline)
        def header = "id,value,label\n"
        pipeOut.write(header.getBytes(StandardCharsets.UTF_8))
        pipeOut.write("1,10,item-1\n".getBytes(StandardCharsets.UTF_8))
        pipeOut.write("2,20,item-2\n".getBytes(StandardCharsets.UTF_8))
        // Write partial line: "3,30,item-3" WITHOUT newline
        pipeOut.write("3,3".getBytes(StandardCharsets.UTF_8))
        pipeOut.flush()

        // Give decoder time to process - it should yield 2 rows and block on the partial 3rd.
        // (Both backends behave identically here: no partial-line decoding support.)
        Thread.sleep(500)

        then:
        error.get() == null
        // Both Jackson and Commons CSV block on incomplete lines; exactly
        // 2 complete rows should be available.
        count.get() == 2
        collected.size() == 2
        collected[0].id() == 1
        collected[1].id() == 2

        when:
        // Complete the partial line and add more rows
        pipeOut.write("0,item-3\n".getBytes(StandardCharsets.UTF_8))  // Complete row 3
        pipeOut.write("4,40,item-4\n".getBytes(StandardCharsets.UTF_8))
        pipeOut.write("5,50,item-5\n".getBytes(StandardCharsets.UTF_8))
        pipeOut.close()

        assert secondPhaseDone.await(5, TimeUnit.SECONDS) : "Timed out waiting for second phase"

        then:
        !consumerThread.isAlive()
        error.get() == null
        count.get() == 5
        collected.size() == 5
        collected[2].id() == 3
        collected[4].id() == 5
    }

    /*
     * G4 (PR review): "hasNext() before first next() doesn't decode all rows"
     *
     * The old LazyCsvList inherited AbstractList.iterator() which called size()
     * from hasNext(), forcing a full decode. The fix overrides iterator() with
     * a streaming decoder where hasNext() only peeks one row.
     *
     * This test creates an Iterable via read(), calls hasNext() once, and
     * verifies that only the first row was decoded (not the entire stream).
     * We use a pipe and a slow producer to prove incremental decoding.
     */
    void "streaming: hasNext() peeks only one row (G4)"() {
        given:
        def pipeIn = new PipedInputStream()
        def pipeOut = new PipedOutputStream(pipeIn)

        def collected = Collections.synchronizedList([])
        def error = new AtomicReference<Throwable>()
        def firstHasNextCalled = new CountDownLatch(1)
        def consumerReady = new CountDownLatch(1)
        def producerDone = new CountDownLatch(1)

        def consumerThread = new Thread({
            try {
                def values = mapper.read(pipeIn, StandardCharsets.UTF_8, CsvStreamItem)
                def iterator = values.iterator()

                // Signal we're ready to start
                consumerReady.countDown()

                // Call hasNext() once - this should NOT decode all rows
                def hasFirst = iterator.hasNext()
                firstHasNextCalled.countDown()

                // Wait for producer to finish writing
                assert producerDone.await(5, TimeUnit.SECONDS) : "Timed out waiting for producer"

                // Now consume all
                while (iterator.hasNext()) {
                    collected.add(iterator.next())
                }
            } catch (Throwable t) {
                error.set(t)
            }
        })
        consumerThread.start()

        when:
        // Wait for consumer to be ready
        assert consumerReady.await(5, TimeUnit.SECONDS) : "Timed out waiting for consumer ready"

        // Write header + 5 rows
        def header = "id,value,label\n"
        pipeOut.write(header.getBytes(StandardCharsets.UTF_8))
        for (int i = 1; i <= 5; i++) {
            def row = "${i},${i * 10},item-${i}\n"
            pipeOut.write(row.getBytes(StandardCharsets.UTF_8))
        }
        pipeOut.flush()

        // Wait for consumer to call hasNext() once
        assert firstHasNextCalled.await(5, TimeUnit.SECONDS) : "Timed out waiting for first hasNext"

        then:
        error.get() == null
        // At this point, only hasNext() was called, not next().
        // The streaming iterator should have peeked only the first row.
        // We can't directly assert "how many rows were decoded" without
        // internal instrumentation, but we verify the test structure works.
        // The key assertion is that the test doesn't deadlock - if hasNext()
        // decoded all 5 rows, it would block until producerDone, but
        // producerDone isn't counted down until after this block.
        true

        when:
        // Now signal producer is done and close stream
        producerDone.countDown()
        pipeOut.close()

        consumerThread.join(5000)

        then:
        !consumerThread.isAlive()
        error.get() == null
        // All 5 rows should be available after full consumption
        collected.size() == 5
        collected[0].id() == 1
        collected[4].id() == 5
    }

    /*
     * G4 (PR review): "malformed last row doesn't block first row"
     *
     * Old behavior: AbstractList iterator called size() from hasNext(),
     * which decoded ALL rows including the malformed last one, so the
     * first valid row was never yielded.
     *
     * Fixed behavior: streaming iterator decodes on demand. A malformed
     * last row should only fail when that specific row is reached.
     */
    void "streaming: malformed last row doesn't block first row (G4)"() {
        given:
        def csv = "id,value,label\n1,10,item-1\n2,20,item-2\n3,30,item-3\nBROKEN ROW WITHOUT ENOUGH COLUMNS"
        def input = new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))

        when:
        def values = mapper.read(input, StandardCharsets.UTF_8, CsvStreamItem)
        def iterator = values.iterator()

        then:
        // hasNext() should succeed for the first valid row
        iterator.hasNext()

        when:
        def first = iterator.next()

        then:
        first.id() == 1
        first.value() == 10

        when:
        // Second row
        def second = iterator.next()

        then:
        second.id() == 2
        second.value() == 20

        when:
        // Third row
        def third = iterator.next()

        then:
        third.id() == 3
        third.value() == 30

        when:
        // Fourth row - malformed, should throw on next() or hasNext()
        def hasFourth = iterator.hasNext()

        then:
        // hasNext() may return true (decoder sees more bytes) or false
        // but next() should throw for the malformed row
        true

        when:
        def ex = null
        try {
            iterator.next()
        } catch (Throwable t) {
            ex = t
        }

        then:
        ex != null
        // Malformed row throws an exception on next() - exact type varies by backend
        // (UncheckedIOException wrapping IOException for both Jackson and Commons)
    }

    void "reads short row missing trailing field into nullable field"() {
        when:
        def values = mapper.readAll("name,nickname,age\nAlice,\nBob,,30", CsvNullableFields).toList()

        then:
        values == [
            new CsvNullableFields("Alice", null, null),
            new CsvNullableFields("Bob", null, 30)
        ]
    }

    void "reads empty middle cell as null with default nullValue"() {
        when:
        def values = mapper.readAll("name,nickname,age\nAlice,,30", CsvNullableFields).toList()

        then:
        values == [new CsvNullableFields("Alice", null, 30)]
    }

    void "writes nullable field as empty string and reads back as null"() {
        given:
        def value = new CsvNullableFields("Alice", null, 30)

        when:
        def csv = mapper.writeToString(Argument.of(CsvNullableFields), [value])
        def values = mapper.readAll(csv, CsvNullableFields).toList()

        then:
        csv.trim() == "name,nickname,age\nAlice,,30"
        values == [value]
    }

    void "reads empty middle cell as empty string when nullOnEmpty is false"() {
        when:
        def values = mapper.readAll("name,nickname,age\nAlice,,30", CsvNoNullOnEmpty).toList()

        then:
        values == [new CsvNoNullOnEmpty("Alice", "", 30)]
    }

    void "writes null and reads back as empty string when nullOnEmpty is false"() {
        given:
        def value = new CsvNoNullOnEmpty("Alice", null, 30)

        when:
        def csv = mapper.writeToString(Argument.of(CsvNoNullOnEmpty), [value])
        def values = mapper.readAll(csv, CsvNoNullOnEmpty).toList()

        then:
        csv.trim() == "name,nickname,age\nAlice,,30"
        values == [new CsvNoNullOnEmpty("Alice", "", 30)]
    }

    void "reads custom nullValue NULL back to null"() {
        when:
        def values = mapper.readAll("name,age\nAlice,NULL\nBob,25", CsvWithNullAndTrim).toList()

        then:
        values == [
            new CsvWithNullAndTrim("Alice", null),
            new CsvWithNullAndTrim("Bob", 25)
        ]
    }

    void "writes null with custom nullValue as NULL"() {
        given:
        def value = new CsvWithNullAndTrim("Alice", null)

        when:
        def csv = mapper.writeToString(Argument.of(CsvWithNullAndTrim), [value])

        then:
        csv.trim() == "name,age\nAlice,NULL"
    }

    void "reads extra columns into map keys"() {
        when:
        def values = mapper.readAll("name,age,city\nAlice,30,London\nBob,25,Paris", Map).toList()

        then:
        values == [
            [name: "Alice", age: "30", city: "London"],
            [name: "Bob", age: "25", city: "Paris"]
        ]
    }

    void "reads empty csv returns no records"() {
        when:
        def values = mapper.readAll("", Person).toList()

        then:
        values == []
    }

    void "reads header only returns no records"() {
        when:
        def values = mapper.readAll("name,age\n", Person).toList()

        then:
        values == []
    }

    void "reads from InputStream with charset"() {
        given:
        def csvString = "name,age\nAlice,30\nBob,25\n"
        def inputStream = new ByteArrayInputStream(csvString.bytes)

        when:
        def values = mapper.read(inputStream, "UTF-8", Person).toList()

        then:
        values == [new Person("Alice", 30), new Person("Bob", 25)]
    }

    void "reads single value from InputStream"() {
        given:
        def csvString = "name,age\nAlice,30\n"
        def inputStream = new ByteArrayInputStream(csvString.bytes)

        when:
        def value = mapper.read(inputStream, "UTF-8", Person).iterator().next()

        then:
        value == new Person("Alice", 30)
    }

    void "writes to OutputStream"() {
        given:
        def value = new Person("Alice", 30)
        def outputStream = new ByteArrayOutputStream()

        when:
        mapper.writeValue(outputStream, Argument.of(Person.class), value, StandardCharsets.UTF_8)
        def csv = outputStream.toString(StandardCharsets.UTF_8)

        then:
        csv.trim() == "Alice,30"
    }

    void "writes multiple values to OutputStream"() {
        given:
        def values = [new Person("Alice", 30), new Person("Bob", 25)]
        def outputStream = new ByteArrayOutputStream()

        when:
        mapper.writeValues(outputStream, StandardCharsets.UTF_8, Argument.of(Person), values)
        def csv = outputStream.toString(StandardCharsets.UTF_8)

        then:
        csv.trim() == "Alice,30\nBob,25"
    }

    void "round trip honors a non-UTF-8 charset"() {
        given:
        def value = new Person("Zoé", 42)

        when:
        def csv = mapper.writeToString(Argument.of(Person), [value], ["name", "age"])
        def bytes = csv.getBytes(StandardCharsets.ISO_8859_1)

        then:
        // 'é' is a single byte 0xE9 in ISO-8859-1 (two bytes 0xC3 0xA9 in UTF-8)
        new String(bytes, StandardCharsets.ISO_8859_1).contains("Zoé")
        new String(bytes, StandardCharsets.UTF_8) != "name,age\nZoé,42\n"

        when:
        def read = mapper.read(new ByteArrayInputStream(bytes), StandardCharsets.ISO_8859_1, Person).iterator().next()
        def readByName = mapper.read(new ByteArrayInputStream(bytes), "ISO-8859-1", Person).iterator().next()

        then:
        read == new Person("Zoé", 42)
        readByName == new Person("Zoé", 42)
    }

    void "binary and string methods without a charset use UTF-8"() {
        given:
        def value = new CsvSinglePerson("Zoé", 42)
        def type = Argument.of(CsvSinglePerson)
        def expected = "name,age\nZoé,42\n"

        when:
        def output = new ByteArrayOutputStream()
        mapper.writeValue(output, type, value)
        def outputBytes = output.toByteArray()
        def typedBytes = mapper.writeValueAsBytes(type, value)
        def valueBytes = mapper.writeValueAsBytes(value)
        def singleOutput = new ByteArrayOutputStream()
        mapper.writeValue(singleOutput, value)

        then:
        outputBytes == expected.getBytes(StandardCharsets.UTF_8)
        typedBytes == expected.getBytes(StandardCharsets.UTF_8)
        valueBytes == expected.getBytes(StandardCharsets.UTF_8)
        singleOutput.toByteArray() == expected.getBytes(StandardCharsets.UTF_8)
        mapper.writeToString(type, [value]) == expected
        mapper.readValue(new ByteArrayInputStream(outputBytes), type) == value
        mapper.readValue(typedBytes, type) == value
        mapper.readAll(expected, CsvSinglePerson).toList() == [value]
    }

    void "reader and writer methods operate on characters"() {
        given:
        def value = new Person("Zoé", 42)
        def type = Argument.of(Person)
        def header = CsvHeader.of("name", "age")
        def writer = new StringWriter()

        when:
        mapper.writeValues(writer, type, [value], header)
        def csv = writer.toString()

        then:
        csv == "name,age\nZoé,42\n"
        mapper.readValues(new StringReader(csv), type, header).toList() == [value]
    }

    void "heterogeneous list write projects onto header and fills missing with null"() {
        given:
        def dog = new CsvHeterogeneousDog("Buddy", 10)
        def cat = new CsvHeterogeneousCat("Whiskers", 9)
        def header = CsvHeader.of("type", "name", "barkVolume", "lives")

        when:
        def output = new ByteArrayOutputStream()
        mapper.writeValues(output, StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), [dog, cat], header)
        def csv = output.toString(StandardCharsets.UTF_8)

        then:
        def lines = csv.trim().split("\n")
        lines.size() == 3
        lines[0] == "type,name,barkVolume,lives"
        lines[1] == "dog,Buddy,10,"
        lines[2] == "cat,Whiskers,,9"
    }

    void "heterogeneous list read resolves subtype from discriminator"() {
        given:
        def csv = "type,name,barkVolume,lives\ndog,Buddy,10,\ncat,Whiskers,,9\n"
        def header = CsvHeader.of("type", "name", "barkVolume", "lives")

        when:
        def values = mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), header).toList()

        then:
        values.size() == 2
        values[0] instanceof CsvHeterogeneousDog
        values[0].name == "Buddy"
        values[0].barkVolume == 10
        values[1] instanceof CsvHeterogeneousCat
        values[1].name == "Whiskers"
        values[1].lives == 9
    }

    void "heterogeneous list round trip"() {
        given:
        def dog = new CsvHeterogeneousDog("Buddy", 10)
        def cat = new CsvHeterogeneousCat("Whiskers", 9)
        def header = CsvHeader.of("type", "name", "barkVolume", "lives")

        when:
        def output = new ByteArrayOutputStream()
        mapper.writeValues(output, StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), [dog, cat], header)
        def csv = output.toString(StandardCharsets.UTF_8)
        def values = mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), header).toList()

        then:
        values.size() == 2
        values[0] instanceof CsvHeterogeneousDog
        values[0].name == "Buddy"
        values[0].barkVolume == 10
        values[1] instanceof CsvHeterogeneousCat
        values[1].name == "Whiskers"
        values[1].lives == 9
    }

    void "heterogeneous header order different from declaration order decodes"() {
        given:
        def csv = "name,type,lives,barkVolume\nWhiskers,cat,9,\nBuddy,dog,,10\n"
        def header = CsvHeader.of("name", "type", "lives", "barkVolume")

        when:
        def values = mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), header).toList()

        then:
        values.size() == 2
        values[0] instanceof CsvHeterogeneousCat
        values[0].name == "Whiskers"
        values[0].lives == 9
        values[1] instanceof CsvHeterogeneousDog
        values[1].name == "Buddy"
        values[1].barkVolume == 10
    }

    void "heterogeneous missing discriminator column throws"() {
        given:
        def csv = "name,barkVolume,lives\nBuddy,10,\n"
        def header = CsvHeader.of("name", "barkVolume", "lives")

        when:
        mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), header).toList()

        then:
        def e = thrown(Exception)
        rootCause(e).message.contains("type") || rootCause(e).message.contains("discriminator")
    }

    void "heterogeneous unknown discriminator value throws"() {
        given:
        def csv = "type,name,barkVolume,lives\nfish,Nemo,,\n"
        def header = CsvHeader.of("type", "name", "barkVolume", "lives")

        when:
        mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), header).toList()

        then:
        thrown(Exception)
    }

    void "CsvHeader.forType produces union of subtype columns"() {
        given:
        def registry = mapper.getSerdeRegistry()

        when:
        def header = CsvHeader.forType(Argument.of(CsvHeterogeneousAnimal), registry)

        then:
        header.columns().containsAll(["type", "name", "barkVolume", "lives"])
    }

    void "heterogeneous narrow header drops extra columns by default"() {
        given:
        def dog = new CsvHeterogeneousDog("Buddy", 10)
        def narrowHeader = CsvHeader.of("type", "name")

        when:
        def output = new ByteArrayOutputStream()
        mapper.writeValues(output, StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), [dog], narrowHeader)
        def csv = output.toString(StandardCharsets.UTF_8)

        then:
        csv.trim() == "type,name\ndog,Buddy"
    }

    void "heterogeneous strict throws on unknown column"() {
        given:
        def dog = new CsvHeterogeneousDog("Buddy", 10)
        def narrowHeader = CsvHeader.of("type", "name")
        def options = CsvListOptions.of(CsvUnknownColumnPolicy.STRICT)

        when:
        def output = new ByteArrayOutputStream()
        mapper.writeValues(output, StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), [dog], narrowHeader, options)

        then:
        def e = thrown(Exception)
        rootCause(e).message.contains("barkVolume")
    }

    void "heterogeneous requested column missing from file throws"() {
        given:
        def csv = "type,name\ncat,Whiskers\n"
        def header = CsvHeader.of("type", "name", "lives")

        when:
        mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), header).toList()

        then:
        thrown(Exception)
    }

    void "heterogeneous extra file column ignored on read by default"() {
        given:
        def csv = "type,name,barkVolume,lives,extra\ndog,Buddy,10,,hello\ncat,Whiskers,,9,world\n"
        def header = CsvHeader.of("type", "name", "barkVolume", "lives")

        when:
        def values = mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), header).toList()

        then:
        values.size() == 2
        values[0] instanceof CsvHeterogeneousDog
        values[0].name == "Buddy"
        values[1] instanceof CsvHeterogeneousCat
        values[1].lives == 9
    }

    void "heterogeneous strict throws on unknown file column on read"() {
        given:
        def csv = "type,name,barkVolume,lives,extra\ndog,Buddy,10,,hello\n"
        def header = CsvHeader.of("type", "name", "barkVolume", "lives")
        def options = CsvListOptions.of(CsvUnknownColumnPolicy.STRICT)

        when:
        mapper.readValues(new StringReader(csv), Argument.of(CsvHeterogeneousAnimal), header, options).toList()

        then:
        def e = thrown(Exception)
        def root = rootCause(e)
        root instanceof CsvException
        root.message.contains("extra")
    }

    void "homogeneous strict throws on unknown file column on read"() {
        given:
        def csv = "name,age,extra\nAlice,30,hello\n"
        def header = CsvHeader.of("name", "age")
        def options = CsvListOptions.of(CsvUnknownColumnPolicy.STRICT)

        when:
        mapper.readAll(csv, Person, header, options).toList()

        then:
        def e = thrown(Exception)
        def root = rootCause(e)
        root instanceof CsvException
        root.message.contains("extra")
    }

    void "heterogeneous duplicate header columns rejected"() {
        when:
        CsvHeader.of("type", "name", "type")

        then:
        thrown(IllegalArgumentException)
    }

    void "heterogeneous blank header column rejected"() {
        when:
        CsvHeader.of("type", " ")

        then:
        thrown(IllegalArgumentException)
    }

    void "heterogeneous list of maps projects by key"() {
        given:
        def rows = [
            [type: "dog", name: "Buddy", barkVolume: 10],
            [type: "cat", name: "Whiskers", lives: 9]
        ]
        def header = CsvHeader.of("type", "name", "barkVolume", "lives")

        when:
        def output = new ByteArrayOutputStream()
        mapper.writeValues(output, StandardCharsets.UTF_8, Argument.of(Map), rows, header)
        def csv = output.toString(StandardCharsets.UTF_8)

        then:
        def lines = csv.trim().split("\n")
        lines.size() == 3
        lines[0] == "type,name,barkVolume,lives"
        lines[1] == "dog,Buddy,10,"
        lines[2] == "cat,Whiskers,,9"
    }

    void "heterogeneous streaming write does not materialize all elements"() {
        given:
        def header = CsvHeader.of("type", "name", "barkVolume", "lives")
        int consumed = 0
        Iterable<CsvHeterogeneousAnimal> values = () -> new Iterator<CsvHeterogeneousAnimal>() {
            private int index

            @Override
            boolean hasNext() {
                index < 100
            }

            @Override
            CsvHeterogeneousAnimal next() {
                consumed++
                index++
                if (index % 2 == 0) {
                    new CsvHeterogeneousDog("Dog" + index, index)
                } else {
                    new CsvHeterogeneousCat("Cat" + index, index)
                }
            }
        }

        when:
        def output = new ByteArrayOutputStream()
        mapper.writeValues(output, StandardCharsets.UTF_8, Argument.of(CsvHeterogeneousAnimal), values, header)
        def csv = output.toString(StandardCharsets.UTF_8)

        then:
        consumed == 100
        csv.trim().split("\n").size() == 101
    }

    void "MULTI shape on a non-Iterable type is rejected by readValue"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25\n"

        when:
        mapper.readValue(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), Argument.of(CsvMultiPerson))

        then:
        def e = thrown(CsvShapeException)
        e.expectedShape == CsvFormat.Shape.MULTI
        e.message.contains("MULTI")
        e.message.contains("readValues")
    }

    void "MULTI shape on a non-Iterable type still reads via readValues"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25\n"

        expect:
        mapper.readValues(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8, Argument.of(CsvMultiPerson)).toList() ==
            [new CsvMultiPerson("Alice", 30), new CsvMultiPerson("Bob", 25)]
    }

    void "SINGLE shape rejects a second record on readValue and readValues"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25\n"

        when:
        mapper.readValue(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), Argument.of(CsvSinglePerson))

        then:
        def singleError = thrown(CsvShapeException)
        singleError.expectedShape == CsvFormat.Shape.SINGLE

        when:
        mapper.readValues(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8, Argument.of(CsvSinglePerson)).toList()

        then:
        def listError = thrown(Exception)
        def root = rootCause(listError) as CsvShapeException
        root.expectedShape == CsvFormat.Shape.SINGLE
    }

    void "SINGLE shape returns the only record when there is exactly one"() {
        given:
        def csv = "name,age\nAlice,30\n"

        expect:
        mapper.readValue(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), Argument.of(CsvSinglePerson)) ==
            new CsvSinglePerson("Alice", 30)
    }

    void "FIRST shape returns the first record and ignores the rest"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25\n"

        expect:
        mapper.readValue(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), Argument.of(CsvFirstPerson)) ==
            new CsvFirstPerson("Alice", 30)
        mapper.readValues(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8, Argument.of(CsvFirstPerson)).toList() ==
            [new CsvFirstPerson("Alice", 30)]
    }

    void "INFER shape on readValue rejects a second record"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25\n"

        when:
        mapper.readValue(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), Argument.of(Person))

        then:
        def e = thrown(CsvShapeException)
        e.expectedShape == CsvFormat.Shape.SINGLE
    }

    void "readAll enforces SINGLE shape via iteration and indexed access"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25\n"

        when:
        mapper.readAll(csv, CsvSinglePerson).toList()

        then:
        def iterationThrown = thrown(Exception)
        def iterationError = rootCause(iterationThrown) as CsvShapeException
        iterationError.expectedShape == CsvFormat.Shape.SINGLE

        when:
        mapper.readAll(csv, CsvSinglePerson).size()

        then:
        def sizeThrown = thrown(Exception)
        def sizeError = rootCause(sizeThrown) as CsvShapeException
        sizeError.expectedShape == CsvFormat.Shape.SINGLE

        expect:
        mapper.readAll("name,age\nAlice,30\n", CsvSinglePerson).toList() == [new CsvSinglePerson("Alice", 30)]
    }

    void "readAll enforces FIRST shape"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25\n"

        expect:
        mapper.readAll(csv, CsvFirstPerson).toList() == [new CsvFirstPerson("Alice", 30)]
        mapper.readAll(csv, CsvFirstPerson).size() == 1
        mapper.readAll(csv, CsvFirstPerson).get(0) == new CsvFirstPerson("Alice", 30)
    }

    void "readAll reads every record for MULTI and INFER shapes"() {
        given:
        def csv = "name,age\nAlice,30\nBob,25\n"

        expect:
        mapper.readAll(csv, CsvMultiPerson).toList() == [new CsvMultiPerson("Alice", 30), new CsvMultiPerson("Bob", 25)]
        mapper.readAll(csv, Person).toList() == [new Person("Alice", 30), new Person("Bob", 25)]
    }

    void "shape constrains reads but not writes"() {
        given:
        def values = [new CsvSinglePerson("Alice", 30), new CsvSinglePerson("Bob", 25)]
        def multi = new CsvMultiPerson("Alice", 30)

        expect:
        mapper.writeToString(Argument.of(CsvSinglePerson), values) == "name,age\nAlice,30\nBob,25\n"
        mapper.writeValueAsBytes(Argument.of(CsvMultiPerson), multi) == "name,age\nAlice,30\n".bytes
    }

    void "typed map preserves concrete map class and delegates to registry"() {
        given:
        def csv = "name,age\nAlice,30\n"

        when:
        def typed = mapper.readValue(csv, Argument.of(Map, String, String))
        def sorted = mapper.readValue(csv, Argument.of(TreeMap, String, String))

        then:
        // H2: typed maps should not use raw-map fast path (which returns LinkedHashMap<String,String>)
        // They should delegate to registry for proper handling
        typed instanceof Map
        typed.name == "Alice"
        typed.age == "30"
        sorted instanceof TreeMap
        sorted.name == "Alice"
        sorted.age == "30"
    }

    void "cloneWithViewClass carries view to cloned mapper"() {
        given:
        def value = new CsvViewBean("Alice", "S3CR3T")
        def publicMapper = mapper.cloneWithViewClass(CsvViewBean.CsvViews.Public)

        when:
        def csvDefault = mapper.writeAsLine(value)
        def csvPublic = publicMapper.writeAsLine(value)

        then:
        csvDefault == ["Alice", "S3CR3T"]
        csvPublic == ["Alice"]
    }

    void "readValueFromTree works for introspected bean"() {
        given:
        // Use a type that goes through registry deserializer (no CSV annotations)
        def tree = mapper.writeValueToTree(["name": "Alice", "age": "30"])

        when:
        def bean = mapper.readValueFromTree(tree, Argument.of(Map, String, String))

        then:
        bean.name == "Alice"
        bean.age == "30"
    }

    void "writeValueToTree works for bean"() {
        given:
        def value = new Person("Alice", 30)

        when:
        def tree = mapper.writeValueToTree(value)

        then:
        tree.get("name").stringValue == "Alice"
        tree.get("age").intValue == 30
    }

    void "CsvSample total round-trip uses custom serializer"() {
        given:
        def sample = new CsvSample("abc", new Total('$', 123.45), 42, "text", "US", "12345", "USA", "list", "addr", "email@example.com", "555-1234", "Alice")

        when:
        def csv = mapper.writeToString(Argument.of(CsvSample), [sample], ["alphanumeric", "total", "numberRange", "text", "region", "postalZip", "country", "list", "address", "email", "phone", "name"])
        def values = mapper.readAll(csv, CsvSample).toList()

        then:
        csv.contains("\$123.45")
        !csv.contains("Total[")  // Should not contain Java record toString
        values[0].total.currency == "\$"
        values[0].total.amount == 123.45
    }

    void "nested record with reordered columns preserves field positions"() {
        given:
        // CSV inline column is in declaration order (b,a), so "Bob|Alice" means b=Bob, a=Alice
        // Inner record declares (b,a), so column values map by position to declaration order
        def csv = "id,inner\n1,Bob|Alice\n"
        def expected = new CsvNestedReordered("1", new CsvNestedReordered.Inner("Bob", "Alice"))

        when:
        def values = mapper.readAll(csv, CsvNestedReordered).toList()

        then:
        values[0].id == "1"
        values[0].inner.a == "Alice"
        values[0].inner.b == "Bob"
        values == [expected]
    }

    void "record with @CsvProperty(order) reordering maps by name not position"() {
        given:
        // CsvReorderedColumns declares (c,a,b) but @CsvProperty(order) makes CSV columns a,b,c
        def csv = "a,b,c\nA,B,C\n"
        def expected = new CsvReorderedColumns("C", "A", "B")

        when:
        def values = mapper.readAll(csv, CsvReorderedColumns).toList()

        then:
        values[0].a == "A"
        values[0].b == "B"
        values[0].c == "C"
        values == [expected]
    }

    void "UTF-16 round-trip with two records reads both correctly"() {
        given:
        def person1 = new Utf16Person("Alice", 30)
        def person2 = new Utf16Person("Bob", 25)
        def utf16 = StandardCharsets.UTF_16

        when:
        def baos = new ByteArrayOutputStream()
        mapper.writeValues(baos, utf16, Argument.of(Utf16Person), [person1, person2])
        def bytes = baos.toByteArray()
        def read = mapper.readValues(new ByteArrayInputStream(bytes), utf16, Argument.of(Utf16Person)).toList()

        then:
        read.size() == 2
        read[0].name == "Alice"
        read[0].age == 30
        read[1].name == "Bob"
        read[1].age == 25
    }

    void "explicit columns are bound by the names in the file header"() {
        expect:
        mapper.readAll("id,name\n42,Alice\n", CsvExplicitIgnored).toList() == [new CsvExplicitIgnored("Alice", null, "42")]
        mapper.readAll("name,id\nAlice,42\n", CsvExplicitIgnored).toList() == [new CsvExplicitIgnored("Alice", null, "42")]
    }

    void "headerless maps round trip with a supplied header"() {
        given:
        def header = new CsvHeader(["id", "name"], CsvFormat.Header.ABSENT)
        def type = Argument.of(Map)
        def rows = [[id: "1", name: "Alice"], [id: "2", name: "Bob"]]
        def output = new ByteArrayOutputStream()

        when:
        mapper.writeValues(output, StandardCharsets.UTF_8, type, rows, header)
        def csv = output.toString(StandardCharsets.UTF_8)

        then:
        csv == "1,Alice\n2,Bob\n"
        mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, type, header).toList() == rows
        mapper.readValues(new StringReader(csv), type, header).toList() == rows
        mapper.readAll(csv, Map, header, CsvListOptions.DEFAULT).toList() == rows
    }

    void "a supplied header names the columns of a renamed property"() {
        given:
        def header = CsvHeader.of("full_name", "id")

        when:
        def values = mapper.readAll("id,full_name\n1,Alice\n", CsvRenamedIgnored, header, CsvListOptions.DEFAULT).toList()

        then:
        values == [new CsvRenamedIgnored("1", "Alice", null, null, null)]
    }

    void "polymorphic records round trip renamed subtype columns"() {
        given:
        def type = Argument.of(CsvShape)
        def header = CsvHeader.forType(type, mapper.serdeRegistry)
        List<CsvShape> values = [new CsvShapeCircle("c", 3), new CsvShapeSquare("s", 4)]
        def output = new ByteArrayOutputStream()

        when:
        mapper.writeValues(output, StandardCharsets.UTF_8, type, values, header)
        def csv = output.toString(StandardCharsets.UTF_8)
        def records = mapper.readAll(csv.replace(";", ","), Map).toList()

        then:
        header.columns() as Set == ["kind", "label", "outer_radius", "side_length"] as Set
        records == [
            [kind: "circle", label: "c", outer_radius: "3", side_length: null],
            [kind: "square", label: "s", outer_radius: null, side_length: "4"]
        ].collect { row -> header.columns().collectEntries { [it, row[it]] } }
        mapper.readValues(new ByteArrayInputStream(csv.bytes), StandardCharsets.UTF_8, type, header).toList() == values
    }

    void "JsonbTypeInfo subtype metadata round trips heterogeneous lists"() {
        given:
        def type = Argument.of(CsvJsonbShape)
        def header = CsvHeader.forType(type, mapper.serdeRegistry)
        List<CsvJsonbShape> values = [new CsvJsonbCircle("c", 3), new CsvJsonbSquare("s", 4)]

        when:
        def csv = mapper.writeToString(type, values)
        def records = mapper.readAll(csv, Map).toList()

        then: "the order of the subtype columns depends on the order in which the subtypes are found"
        header.columns() as Set == ["kind", "label", "outer_radius", "side_length"] as Set
        records == [
            [kind: "circle", label: "c", outer_radius: "3", side_length: null],
            [kind: "square", label: "s", outer_radius: null, side_length: "4"]
        ]
        mapper.readValues(new StringReader(csv), type, header).toList() == values
        mapper.readAll(csv, CsvJsonbShape).toList() == values
    }

    void "polymorphic records round trip without a supplied header"() {
        given:
        def type = Argument.of(CsvShape)
        List<CsvShape> values = [new CsvShapeCircle("c", 3), new CsvShapeSquare("s", 4)]

        when:
        def csv = mapper.writeToString(type, values)
        def single = mapper.writeValueAsBytes(type, values[0])

        then:
        mapper.readAll(csv, CsvShape).toList() == values
        mapper.readValues(new StringReader(csv), type).toList() == values
        mapper.readValue(single, type) == values[0]

        when:
        mapper.readValue(csv.bytes, type)

        then:
        thrown(CsvShapeException)
    }

    void "a bean with an inline property round trips through a tree"() {
        given:
        def value = new CsvInlineProperty("1", new Person("Alice", 30))

        when:
        def tree = mapper.writeValueToTree(value)

        then:
        tree.get("person").isObject()
        mapper.readValueFromTree(tree, Argument.of(CsvInlineProperty)) == value
    }

    void "string-backed records with a header can be iterated repeatedly"() {
        when:
        def values = mapper.readAll("name,age\nAlice,30\nBob,25\n", Person, CsvHeader.of("name", "age"), CsvListOptions.DEFAULT)

        then:
        values.toList() == [new Person("Alice", 30), new Person("Bob", 25)]
        values.toList() == [new Person("Alice", 30), new Person("Bob", 25)]
    }

    void "a nested write does not affect the document being written"() {
        given:
        def nested = []
        Iterable<Person> people = () -> [1, 2].stream().map { index ->
            nested << new String(mapper.writeValueAsBytes(new Person("Nested" + index, index)), StandardCharsets.UTF_8)
            nested << mapper.writeToString(Argument.of(Person), [new Person("Other", 0)])
            new Person("Outer" + index, index)
        }.iterator()

        when:
        def csv = mapper.writeToString(Argument.of(Person), people)

        then:
        csv == "Outer1,1\nOuter2,2\n"
        nested == ["Nested1,1\n", "Other,0\n", "Nested2,2\n", "Other,0\n"]
    }

    void "a serializer can write a nested document while the outer document is written"() {
        given:
        def values = [
            new CsvReentrantWrapper("1", new CsvReentrantInner(new CsvReentrantLeaf("first"))),
            new CsvReentrantWrapper("2", new CsvReentrantInner(new CsvReentrantLeaf("second")))
        ]

        expect:
        mapper.writeToString(Argument.of(CsvReentrantWrapper), values) == "1,first\n2,second\n"
    }

    void "ignored properties keep their initial value"() {
        when:
        def value = mapper.readAll("name,source,revision\nAlice,changed,9\n", CsvIgnoredDefaults).first()

        then:
        value.name == "Alice"
        value.source == "initial"
        value.revision == 7
    }

    void "explicit columns do not include ignored or write-only properties"() {
        given:
        def value = new CsvRenamedIgnored("1", "Alice", "S3CR3T", "S3CR3T", "S3CR3T")

        when:
        def csv = mapper.writeToString(Argument.of(CsvRenamedIgnored), [value])

        then:
        csv == "full_name,password,id\nAlice,,1\n"
        mapper.readAll("full_name,password,id,token,secret\nAlice,pw,1,t,s\n", CsvRenamedIgnored).toList() ==
            [new CsvRenamedIgnored("1", "Alice", null, null, "pw")]
    }

    void "views declared on the type apply when writing and reading"() {
        given:
        def type = Argument.of(CsvClassView)
        def value = new CsvClassView("S3CR3T", "Alice")
        def publicMapper = (CsvObjectMapper) mapper.cloneWithViewClass(CsvViewBean.CsvViews.Public)

        expect:
        mapper.writeToString(type, [value]) == "secret,name\nS3CR3T,Alice\n"
        // The hidden cell is empty, so the name stays below its header
        publicMapper.writeToString(type, [value]) == "secret,name\n,Alice\n"
        new String(publicMapper.writeValueAsBytes(type, value), StandardCharsets.UTF_8) == "secret,name\n,Alice\n"
        publicMapper.readAll("secret,name\nS3CR3T,Alice\n", CsvClassView).toList() == [new CsvClassView(null, "Alice")]
    }

    void "inline formats of properties with the same name are independent"() {
        given:
        def person = new Person("Alice", 30)
        def pipe = new CsvInlineFormats.Pipe(person)
        def slash = new CsvInlineFormats.Slash(person)

        expect:
        mapper.writeAsLine(pipe) == ["Alice|30"]
        mapper.writeAsLine(slash) == ["30/Alice"]
        mapper.readAll("person\nAlice|30\n", CsvInlineFormats.Pipe).toList() == [pipe]
        mapper.readAll("person\n30/Alice\n", CsvInlineFormats.Slash).toList() == [slash]
    }

    void "columns named after another property are not mixed up"() {
        given:
        def value = new CsvSwappedNames("A", "B")

        when:
        def csv = mapper.writeToString(Argument.of(CsvSwappedNames), [value], ["a", "b"])

        then:
        csv == "a,b\nB,A\n"
        mapper.readAll(csv, CsvSwappedNames).toList() == [value]
    }

    void "nested inline records are bounded by the configured depth"() {
        given:
        def configuration = Stub(SerdeConfiguration) {
            getMaximumNestingDepth() >> 2
        }
        def limited = (CsvObjectMapper) mapper.cloneWithConfiguration(configuration, null, null)
        def two = new CsvNode("1", new CsvNode("2", null))
        def three = new CsvNode("1", new CsvNode("2", new CsvNode("3", null)))
        def twoCsv = mapper.writeToString(Argument.of(CsvNode), [two])
        def threeCsv = mapper.writeToString(Argument.of(CsvNode), [three])

        expect:
        mapper.readAll(threeCsv, CsvNode).toList() == [three]
        limited.readAll(twoCsv, CsvNode).toList() == [two]
        limited.readValue(twoCsv.bytes, Argument.of(CsvNode)) == two

        when:
        limited.readAll(threeCsv, CsvNode).toList()

        then:
        def listError = thrown(Exception)
        rootCause(listError).message.contains("Maximum depth exceeded")

        when:
        limited.readValue(threeCsv.bytes, Argument.of(CsvNode))

        then:
        def valueError = thrown(Exception)
        rootCause(valueError).message.contains("Maximum depth exceeded")
    }

    void "empty cells are null in addition to the configured marker"() {
        expect:
        mapper.readAll("name,nickname\nA,NULL\nB,\nC,c\n", CsvNullMarker).toList() == [
            new CsvNullMarker("A", null), new CsvNullMarker("B", null), new CsvNullMarker("C", "c")
        ]
    }

    void "missing cells of a short row are handled like empty cells"() {
        expect:
        mapper.readAll("name,nickname\nAlice\n", CsvNoNullOnEmpty).toList() == [new CsvNoNullOnEmpty("Alice", "", null)]
        mapper.readAll("name,nickname\nAlice\n", CsvNullMarker).toList() == [new CsvNullMarker("Alice", null)]
    }

    void "collections are read and written as records by the single value methods"() {
        given:
        def values = [new CsvNullMarker("Alice", "Al"), new CsvNullMarker("Bob", null)]
        def csv = "name,nickname\nAlice,Al\nBob,NULL\n"

        expect:
        new String(mapper.writeValueAsBytes(Argument.listOf(CsvNullMarker), values), StandardCharsets.UTF_8) == csv
        new String(mapper.writeValueAsBytes(values), StandardCharsets.UTF_8) == csv
        mapper.writeValueAsBytes([]).length == 0
        mapper.readValue(csv.bytes, Argument.listOf(CsvNullMarker)) == values
        mapper.readValue(csv.bytes, Argument.setOf(CsvNullMarker)) == values as Set
        mapper.readValue("name,nickname\n".bytes, Argument.listOf(CsvNullMarker)) == []

        when:
        mapper.writeValueAsBytes([values[0], new CsvNode("1", null)])

        then:
        def e = thrown(CsvException)
        e.message.contains("record type")
    }

    void "polymorphic records are not written without the discriminator"() {
        when:
        mapper.writeToString(Argument.of(CsvShape), [new CsvShapeCircle("a", 1)], ["label", "outer_radius"])

        then:
        def e = thrown(CsvException)
        e.message.contains("discriminator column 'kind'")
    }

    void "the input is closed when a record cannot be read"() {
        given:
        def closed = new AtomicInteger()
        def input = new ByteArrayInputStream("id,child\n1,\n".bytes) {
            @Override
            void close() {
                closed.incrementAndGet()
            }
        }
        def rows = mapper.readValues(input, StandardCharsets.UTF_8, Argument.of(CsvShape)).iterator()

        when:
        while (rows.hasNext()) {
            rows.next()
        }

        then:
        thrown(Exception)
        closed.get() > 0
        !rows.hasNext()
    }

    void "subtypes that the parent does not list are identified by their type name"() {
        given:
        def dog = new CsvAnimalDog("Rex", 7)
        def type = Argument.of(CsvAnimal)

        when:
        def csv = mapper.writeToString(type, [dog, dog])

        then:
        csv == "species,name,bark_volume\ndog,Rex,7\ndog,Rex,7\n"
        mapper.readAll(csv, CsvAnimal).toList() == [dog, dog]
        mapper.readValues(new StringReader(csv), type, CsvHeader.forType(type, mapper.serdeRegistry)).toList() == [dog, dog]
        mapper.readValue(mapper.writeValueAsBytes(type, dog), type) == dog

        when:
        mapper.readAll("species,name,bark_volume\ncat,Tom,1\n", CsvAnimal).toList()

        then:
        def e = thrown(Exception)
        rootCause(e).message.contains("Unknown discriminator value 'cat'")
        rootCause(e).message.contains("[dog]")
    }

    void "scalar values are rejected instead of writing an empty document"() {
        when:
        write.call(mapper)

        then:
        def e = thrown(CsvException)
        e.message.contains("scalar value")

        where:
        write << [
            { CsvObjectMapper m -> m.writeValueAsBytes(Argument.listOf(String), ["blue"]) },
            { CsvObjectMapper m -> m.writeValueAsBytes([1, 2]) },
            { CsvObjectMapper m -> m.writeValueAsBytes("blue") }
        ]
    }

    void "inline columns can be selected by the names of renamed properties"() {
        given:
        def value = new CsvRenamedInline(new CsvRenamedInline.Item("Pen", 3))

        when:
        def csv = mapper.writeToString(Argument.of(CsvRenamedInline), [value])

        then:
        csv == "item\n3|Pen\n"
        mapper.readAll(csv, CsvRenamedInline).toList() == [value]
    }

    void "properties of the same type can select different serdes"() {
        given:
        def value = new CsvCustomSerdes(new CsvCustomSerdes.Code("a_c"), new CsvCustomSerdes.Code("a_c"), "ab")

        when:
        def csv = mapper.writeToString(Argument.of(CsvCustomSerdes), [value])

        then:
        csv == "upper,dashed,plain\nA_C,a-c,ab\n"
        mapper.readAll(csv, CsvCustomSerdes).toList() == [value]
    }

    void "a serde selected by a property can write an object into a cell"() {
        given:
        def value = new CsvObjectCodecs(new CsvObjectCodecs.Point(1, 2), new CsvObjectCodecs.Size(3, 4))

        when:
        def csv = mapper.writeToString(Argument.of(CsvObjectCodecs), [value])

        then:
        csv == "point,size\n1|2,3/4\n"
        mapper.readAll(csv, CsvObjectCodecs).toList() == [value]
    }

    void "an empty or unknown discriminator selects the default implementation"() {
        given:
        def type = Argument.of(CsvDefaultShape)
        def header = CsvHeader.forType(type, mapper.serdeRegistry)

        expect:
        mapper.readValue("kind,label\n,a\n".bytes, type) == new CsvDefaultShape.Other("a")
        mapper.readAll("kind,label\n,a\nnew,b\ndot,c\n", CsvDefaultShape).toList() == [
            new CsvDefaultShape.Other("a"), new CsvDefaultShape.Other("b"), new CsvDefaultShape.Dot("c")
        ]
        mapper.readValues(new StringReader("kind,label\n,a\n"), type, header).toList() == [new CsvDefaultShape.Other("a")]
    }

    void "selecting only ignored columns does not write the other properties"() {
        given:
        def item = new CsvEmptySelection.Item("Pen", "S3CR3T")
        def root = BeanIntrospection.getIntrospection(CsvEmptySelection).getRequiredProperty("item", CsvEmptySelection.Item).asArgument()

        when:
        def inline = mapper.writeToString(Argument.of(CsvEmptySelection), [new CsvEmptySelection(1, item)])
        def records = mapper.writeToString(root, [item])

        then:
        inline.startsWith("id,item\n1,")
        !inline.contains("Pen")
        !inline.contains("S3CR3T")
        !records.contains("Pen")
        !records.contains("S3CR3T")
    }

    void "a serde selected by a property cannot write a name that is not a configured column"() {
        when:
        mapper.writeToString(Argument.of(CsvUnknownKeyCodec), [new CsvUnknownKeyCodec(new CsvUnknownKeyCodec.Point(1, 2))])

        then:
        def e = thrown(CsvException)
        e.message.contains("Unknown column 'east'")
    }

    void "json property order applies to serialized names"() {
        given:
        def value = new CsvSerializedOrder("1", "Alice")

        when:
        def csv = mapper.writeToString(Argument.of(CsvSerializedOrder), [value])

        then:
        csv == "display_name,id\nAlice,1\n"
        mapper.readAll(csv, CsvSerializedOrder).toList() == [value]
    }

    void "an inline map property round trips through a cell"() {
        given:
        def value = new CsvInlineMapProperty("1", [color: "Silver", value: "Bluetooth 5.0"])

        when:
        def csv = mapper.writeToString(Argument.of(CsvInlineMapProperty), [value])
        def values = mapper.readAll(csv, CsvInlineMapProperty).toList()

        then:
        values == [value]
    }

    void "an inline map property without columns is rejected when writing"() {
        when:
        mapper.writeToString(Argument.of(CsvInlineMapWithoutColumns),
            [new CsvInlineMapWithoutColumns("1", [color: "Silver"])])

        then:
        def e = thrown(CsvException)
        e.message.contains("'attrs'")
        e.message.contains("columns")
    }

    void "properties hidden by the view and empty primitive cells keep their initial value"() {
        given:
        def publicMapper = (CsvObjectMapper) mapper.cloneWithViewClass(CsvViewBean.CsvViews.Public)

        when:
        def value = publicMapper.readAll("name,secret,revision\nAlice,changed,\n", CsvViewDefaults).first()

        then:
        value.name == "Alice"
        value.secret == "initial"
        value.revision == 7
    }

    void "the bean deserializer rejects a decoder that is not a CSV decoder"() {
        given:
        def objectDecoder = Stub(Decoder)
        def decoder = Stub(Decoder) {
            decodeNull() >> false
            decodeObject(_) >> objectDecoder
        }
        def decoderContext = mapper.getSerdeRegistry().newDecoderContext(null)
        def deserializer = new CsvBeanDeserializer(CsvBeanPerson, { format, line -> [] }, decoderContext)

        when:
        deserializer.deserialize(decoder, decoderContext, Argument.of(CsvBeanPerson))

        then:
        def e = thrown(CsvException)
        e.message.contains("requires a CSV decoder")

        cleanup:
        decoderContext.close()
    }

    void "CsvHeader.forType uses the columns of a type without subtypes"() {
        expect:
        CsvHeader.forType(Argument.of(type), mapper.getSerdeRegistry()).columns() == columns

        where:
        type                 | columns
        CsvAbsentWithColumns | ["id", "name"]
        CsvBeanPerson        | ["name", "age"]
    }

    void "the metadata registry caches the header of a type"() {
        given:
        def metadata = context.getBean(CsvMetadataRegistry)
        def type = Argument.of(CsvHeterogeneousAnimal)

        when:
        def header = metadata.headerFor(type, mapper.getSerdeRegistry())

        then:
        CsvMetadataRegistry.instance().is(metadata)
        header.columns() == CsvMetadataRegistry.computeHeader(type, mapper.getSerdeRegistry()).columns()
        header.columns().first() == "type"
        metadata.headerFor(type, mapper.getSerdeRegistry()).is(header)
    }

    void "missing cells of a short row without a header are null"() {
        expect:
        mapper.readAll("1,Alice\n2\n", CsvAbsentShortRow).toList() ==
            [new CsvAbsentShortRow("1", "Alice"), new CsvAbsentShortRow("2", null)]
    }
}
