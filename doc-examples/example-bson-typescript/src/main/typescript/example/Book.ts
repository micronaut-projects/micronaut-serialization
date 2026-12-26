import { Serdeable } from "java:io.micronaut.serde.annotation";
import { BsonProperty } from "java:org.bson.codecs.pojo.annotations";
import type { int } from "micronaut";

@Serdeable // <1>
export class Book {
    constructor(
        readonly title: string,
        @BsonProperty("qty") // <2>
        readonly quantity: int
    ) {
    }
}
