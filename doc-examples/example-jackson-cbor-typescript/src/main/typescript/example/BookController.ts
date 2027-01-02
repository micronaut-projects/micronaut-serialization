import { Body, Controller, Post } from "java:io.micronaut.http.annotation";
import { CborMediaTypes } from "java:io.micronaut.serde.cbor";
import { Book } from "./Book";

@Controller("/books")
export class BookController {

    @Post({ processes: CborMediaTypes.APPLICATION_CBOR })
    save(@Body book: Book): Book {
        return book;
    }
}
