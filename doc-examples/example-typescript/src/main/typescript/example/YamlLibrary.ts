import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
export class YamlLibrary {
    constructor(readonly name: string, readonly books: string[]) {
    }
}
