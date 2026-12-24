import { Argument } from "java:io.micronaut.core.type";
import { ObjectMapper } from "java:io.micronaut.serde";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { String as JavaString } from "java:java.lang";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";

@Serdeable
export class Box<I> {
    constructor(readonly item: I) {
    }
}

@MicronautTest
export class BookTest {

    @Inject
    private objectMapper!: ObjectMapper;

    @Test
    testWriteReadBook(): void {
        const result = this.objectMapper.writeValueAsString(new Book("The Stand", 50));

        const written = JSON.parse(result);
        Assertions.assertEquals("qty,title", Object.keys(written).sort().join());
        Assertions.assertEquals("The Stand", written.title);
        Assertions.assertEquals(50, written.qty);

        const book = this.objectMapper.readValue('{"title":"The Stand","qty":50}', Book)!;

        Assertions.assertEquals("The Stand", book.title);
        Assertions.assertEquals(50, book.quantity);
    }

    @Test
    testListOfBooks(): void {
        const result = this.objectMapper.writeValueAsString([
            new Book("The Stand", 50),
            new Book("Godfather", 10),
            new Book("VALIS", 100)
        ]);

        const books = this.objectMapper.readValue(result, Argument.listOf(Book))!;

        Assertions.assertEquals(3, books.size());
        const firstBook = books.get(0);
        Assertions.assertEquals("The Stand", firstBook.title);
        Assertions.assertEquals(50, firstBook.quantity);
    }

    @Test
    testMapOfBooks(): void {
        const result = this.objectMapper.writeValueAsString({
            myBook: new Book("The Stand", 50),
            hisBook: new Book("Godfather", 10),
            herBook: new Book("VALIS", 100)
        });

        const books = this.objectMapper.readValue(result, Argument.mapOf(JavaString, Book))!;

        Assertions.assertEquals(3, books.size());
        const herBook = books.get("herBook")!;
        Assertions.assertEquals("VALIS", herBook.title);
        Assertions.assertEquals(100, herBook.quantity);
    }

    @Test
    testBoxOfBook(): void {
        const result = this.objectMapper.writeValueAsString(new Box(new Book("The Stand", 50)));

        const box: Box<Book> = this.objectMapper.readValue(result, Argument.of(Box, Book))!;

        const book = box.item;
        Assertions.assertEquals("The Stand", book.title);
        Assertions.assertEquals(50, book.quantity);
    }
}
