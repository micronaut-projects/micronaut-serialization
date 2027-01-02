import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { DirectionalContact } from "./DirectionalContact";

@MicronautTest
export class DirectionalNamingTest {

    @Test
    testDirectionalNaming(objectMapper: ObjectMapper): void {
        const json = objectMapper.writeValueAsString(new DirectionalContact("John", "Doe"));

        Assertions.assertEquals('{"first_name":"John","last_name":"Doe"}', json);

        const contact = objectMapper.readValue('{"FirstName":"Jane","LastName":"Smith"}', DirectionalContact)!;

        Assertions.assertEquals("Jane", contact.firstName);
        Assertions.assertEquals("Smith", contact.lastName);
    }
}
