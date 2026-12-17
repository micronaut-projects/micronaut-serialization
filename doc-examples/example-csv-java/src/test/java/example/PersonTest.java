package example;

import io.micronaut.serde.ObjectMapper;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@MicronautTest
public class PersonTest {

    @Test
    void testWriteReadPerson(ObjectMapper objectMapper) throws IOException {
        String result = objectMapper.writeValueAsString(new Person("Alice", 30));

        Person person = objectMapper.readValue(result, Person.class);
        assertNotNull(person);
        assertEquals("Alice", person.name());
        assertEquals(30, person.age());
    }
}
