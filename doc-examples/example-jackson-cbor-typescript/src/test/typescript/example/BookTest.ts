import { CborObjectMapper } from "java:io.micronaut.serde.cbor";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";

@MicronautTest
export class BookTest {

    @Test
    testWriteReadBook(cborObjectMapper: CborObjectMapper): void {
        const bytes = cborObjectMapper.writeValueAsBytes(new Book("The Stand", 50));

        Assertions.assertTrue(bytes.length > 0);
        // CBOR map major type, not JSON text
        Assertions.assertEquals(0xA0, bytes[0]! & 0xE0);

        const book = cborObjectMapper.readValue(bytes, Book)!;

        Assertions.assertEquals("The Stand", book.title);
        Assertions.assertEquals(50, book.quantity);
    }
}
