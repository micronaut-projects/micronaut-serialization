import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
export class ToonBook {
    constructor(readonly title: string, readonly authors: string[]) {
    }
}
