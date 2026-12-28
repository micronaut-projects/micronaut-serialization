package example;

import io.micronaut.core.type.Argument;
import io.micronaut.serde.csv.CsvObjectMapper;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@MicronautTest
class PersonTest {

    // tag::mapper[]
    @Test
    void testReadAndWrite(CsvObjectMapper csv) throws IOException {
        Argument<Person> type = Argument.of(Person.class);
        List<Person> people = List.of(new Person("Alice", 30), new Person("Bob", 25));

        String document = csv.writeToString(type, people);
        assertEquals("name,age\nAlice,30\nBob,25\n", document);

        List<Person> result = new ArrayList<>();
        csv.readAll(document, Person.class).forEach(result::add);
        assertEquals(people, result);
    }
    // end::mapper[]

    // tag::charset[]
    @Test
    void testCharset(CsvObjectMapper csv) throws IOException {
        Argument<Person> type = Argument.of(Person.class);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        csv.writeValues(out, StandardCharsets.ISO_8859_1, type, List.of(new Person("Zo\u00e9", 42)));

        Iterable<Person> people = csv.readValues(
            new ByteArrayInputStream(out.toByteArray()), StandardCharsets.ISO_8859_1, type);
        assertEquals("Zo\u00e9", people.iterator().next().name());
    }
    // end::charset[]
}
