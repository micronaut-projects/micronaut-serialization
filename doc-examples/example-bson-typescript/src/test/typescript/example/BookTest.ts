import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";

@MicronautTest
export class BookTest {

    @Test
    testWriteReadBook(objectMapper: ObjectMapper): void {
        const result = objectMapper.writeValueAsString(new Book("The Stand", 50));

        Assertions.assertEquals('{"title": "The Stand", "qty": 50}', result);

        const book = objectMapper.readValue('{"title":"The Stand","qty":50}', Book)!;

        Assertions.assertEquals("The Stand", book.title);
        Assertions.assertEquals(50, book.quantity);
    }
}
