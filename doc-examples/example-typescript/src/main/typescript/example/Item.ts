import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int } from "micronaut";

@Serdeable
export class Item {
    constructor(readonly id: int, readonly name: string, readonly count: int) {
    }
}
