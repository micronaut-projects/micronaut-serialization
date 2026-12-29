import type { int } from "micronaut";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import { CsvFormat } from "java:io.micronaut.serde.csv.annotation";

@Serdeable // <1>
@CsvFormat({ header: CsvFormat.Header.PRESENT }) // <2>
export class Person {
    constructor(readonly name: string, readonly age: int) {
    }
}
