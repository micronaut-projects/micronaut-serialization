import { Body, Controller, Post } from "java:io.micronaut.http.annotation";
import { YamlMediaTypes } from "java:io.micronaut.serde.yaml";
import { Book } from "./Book";

@Controller
export class YamlBookController {

    @Post({ uri: "/books", processes: YamlMediaTypes.APPLICATION_YAML })
    save(@Body book: Book): Book {
        return book;
    }
}
