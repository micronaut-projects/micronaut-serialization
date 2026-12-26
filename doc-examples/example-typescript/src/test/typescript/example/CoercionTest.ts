import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Item } from "./Item";

@MicronautTest
export class CoercionTest {

    @Test
    testCoercion(objectMapper: ObjectMapper): void {
        const item = objectMapper.readValue("{\"id\": \"1234\", \"name\": 42, \"count\": 9.75}", Item)!;

        Assertions.assertEquals(1234, item.id);
        Assertions.assertEquals("42", item.name);
        Assertions.assertEquals(9, item.count);
    }
}
