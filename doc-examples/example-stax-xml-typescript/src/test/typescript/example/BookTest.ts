import { ObjectMapper } from "java:io.micronaut.serde";
import { XmlObjectMapper } from "java:io.micronaut.serde.xml";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject, Named } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";

@MicronautTest
export class BookTest {

    @Inject
    @Named(XmlObjectMapper.XML_MAPPER_NAME)
    private xmlMapper!: ObjectMapper;

    @Test
    testWriteReadBook(): void {
        const result = this.xmlMapper.writeValueAsString(new Book("978-0307743688", "The Stand", ["Stephen King"]));

        Assertions.assertEquals(
            '<book isbn="978-0307743688"><title>The Stand</title><authors><author>Stephen King</author></authors></book>',
            result
        );

        const book = this.xmlMapper.readValue(result, Book)!;

        Assertions.assertEquals("978-0307743688", book.isbn);
        Assertions.assertEquals("The Stand", book.title);
        Assertions.assertEquals("Stephen King", book.authors.join());
    }
}
