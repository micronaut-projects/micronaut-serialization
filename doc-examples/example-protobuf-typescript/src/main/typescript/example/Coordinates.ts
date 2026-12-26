import { Serdeable } from "java:io.micronaut.serde.annotation";
import { ProtoField, ProtoType } from "java:io.micronaut.serde.protobuf.annotation";
import type { int } from "micronaut";

// tag::clazz[]
@Serdeable
export class Coordinates {
    constructor(
        @ProtoField({ value: 1, type: ProtoType.SFIXED32 }) readonly latitudeMicros: int, // <1>
        @ProtoField({ value: 2, type: ProtoType.SFIXED32 }) readonly longitudeMicros: int
    ) {
    }
}
// end::clazz[]
