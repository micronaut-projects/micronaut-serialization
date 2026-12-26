import { Serdeable } from "java:io.micronaut.serde.annotation";
import { ProtoField, ProtoType } from "java:io.micronaut.serde.protobuf.annotation";
import type { int, long } from "micronaut";

// tag::clazz[]
@Serdeable
export class LegacyReading {
    constructor(
        @ProtoField(1) readonly deviceId: string,
        @ProtoField(2) readonly recordedAt: long,
        @ProtoField({ value: 3, type: ProtoType.SINT32 }) readonly temperatureMilliCelsius: int
    ) {
    }
}
// end::clazz[]
