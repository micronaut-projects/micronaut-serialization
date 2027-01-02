import { Argument } from "java:io.micronaut.core.type";
import { CsvObjectMapper } from "java:io.micronaut.serde.csv";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { ByteArrayInputStream, ByteArrayOutputStream } from "java:java.io";
import { StandardCharsets } from "java:java.nio.charset";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Person } from "./Person";

@MicronautTest
export class PersonTest {

    // tag::mapper[]
    @Test
    testReadAndWrite(csv: CsvObjectMapper): void {
        const type = Argument.of(Person);
        const people = [new Person("Alice", 30), new Person("Bob", 25)];

        const document = csv.writeToString(type, people);
        Assertions.assertEquals("name,age\nAlice,30\nBob,25\n", document);

        const result = [...csv.readAll(document, Person)];
        Assertions.assertEquals("Alice 30, Bob 25", result.map(person => `${person.name} ${person.age}`).join(", "));
    }
    // end::mapper[]

    // tag::charset[]
    @Test
    testCharset(csv: CsvObjectMapper): void {
        const type = Argument.of(Person);
        const out = new ByteArrayOutputStream();
        csv.writeValues(out, StandardCharsets.ISO_8859_1, type, [new Person("Zo\u00e9", 42)]);

        const people = csv.readValues(
            new ByteArrayInputStream(out.toByteArray()), StandardCharsets.ISO_8859_1, type);
        Assertions.assertEquals("Zo\u00e9", [...people][0]!.name);
    }
    // end::charset[]
}
