import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
export class ProgrammaticCode {
    constructor(readonly value: string) {
    }
}
