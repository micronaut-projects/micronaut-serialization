import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int } from "micronaut";

@Serdeable // <1>
export class Book {
    constructor(readonly title: string, readonly quantity: int) {
    }
}
