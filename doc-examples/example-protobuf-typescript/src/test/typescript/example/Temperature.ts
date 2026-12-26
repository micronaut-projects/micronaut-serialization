import { Serdeable } from "java:io.micronaut.serde.annotation";
import { ProtoField, ProtoType } from "java:io.micronaut.serde.protobuf.annotation";
import type { int } from "micronaut";

// tag::clazz[]
@Serdeable
export class AsInt32 {
    constructor(@ProtoField(1) readonly milliCelsius: int) {
    }
}

@Serdeable
export class AsSint32 {
    constructor(@ProtoField({ value: 1, type: ProtoType.SINT32 }) readonly milliCelsius: int) {
    }
}
// end::clazz[]
