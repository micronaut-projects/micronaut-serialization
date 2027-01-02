import { Body, Post } from "java:io.micronaut.http.annotation";
import { Client } from "java:io.micronaut.http.client.annotation";
import { CborMediaTypes } from "java:io.micronaut.serde.cbor";
import { provided } from "micronaut";
import { Book } from "./Book";

@Client("/books")
export abstract class BookClient {

    @Post({ processes: CborMediaTypes.APPLICATION_CBOR })
    save(@Body book: Book): Promise<Book> {
        return provided();
    }
}
