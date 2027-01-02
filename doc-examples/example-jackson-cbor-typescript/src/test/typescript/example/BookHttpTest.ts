import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";
import { BookClient } from "./BookClient";

@MicronautTest
export class BookHttpTest {

    @Test
    async cborHttpRoundTrip(client: BookClient): Promise<void> {
        const saved = await client.save(new Book("The Stand", 50));

        Assertions.assertEquals("The Stand", saved.title);
        Assertions.assertEquals(50, saved.quantity);
    }
}
