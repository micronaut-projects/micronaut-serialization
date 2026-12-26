import { Serdeable } from "java:io.micronaut.serde.annotation";
import { JsonbProperty } from "java:jakarta.json.bind.annotation";
import type { int } from "micronaut";

@Serdeable // <1>
export class Book {
    constructor(
        readonly title: string,
        @JsonbProperty("qty") // <2>
        readonly quantity: int
    ) {
    }
}
