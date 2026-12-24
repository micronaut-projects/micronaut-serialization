import { JsonFilter } from "java:com.fasterxml.jackson.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
@JsonFilter("person-filter") // <1>
export class Person {
    constructor(readonly name: string, readonly preferredName: string | null) {
    }
}
