import { Serdeable } from "java:io.micronaut.serde.annotation";
import { ToonBook } from "./ToonBook";

@Serdeable
export class ToonLibrary {
    constructor(readonly name: string, readonly books: ToonBook[]) {
    }
}
