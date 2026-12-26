import { Serdeable } from "java:io.micronaut.serde.annotation";
import type { int } from "micronaut";

@Serdeable
export class Miles {
    constructor(readonly value: int) {
    }
}
