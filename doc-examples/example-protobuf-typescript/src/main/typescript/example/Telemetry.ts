import { Serdeable } from "java:io.micronaut.serde.annotation";
import { ProtoField, ProtoType } from "java:io.micronaut.serde.protobuf.annotation";
import type { int, long } from "micronaut";

// tag::clazz[]
@Serdeable
export class Telemetry {
    constructor(
        readonly deviceId: string, // <1>
        readonly recordedAt: long,
        @ProtoField({ type: ProtoType.SINT32 }) readonly temperatureMilliCelsius: int
    ) {
    }
}
// end::clazz[]
