import { JsonProperty } from "java:com.fasterxml.jackson.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int } from "micronaut";

@Serdeable // <1>
export class Book {
    constructor(
        readonly title: string,
        @JsonProperty("qty") // <2>
        readonly quantity: int
    ) {
    }
}
