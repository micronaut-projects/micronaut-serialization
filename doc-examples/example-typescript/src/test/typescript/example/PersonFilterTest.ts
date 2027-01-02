import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Person } from "./Person";

@MicronautTest
export class PersonFilterTest {

    @Test
    testWritePersonWithoutPreferredName(objectMapper: ObjectMapper): void {
        const result = objectMapper.writeValueAsString(new Person("Adam", null));
        Assertions.assertEquals('{"name":"Adam"}', result);
    }

    @Test
    testWritePersonWithPreferredName(objectMapper: ObjectMapper): void {
        const result = objectMapper.writeValueAsString(new Person("Adam", "Ad"));
        Assertions.assertEquals('{"preferredName":"Ad"}', result);
    }
}
