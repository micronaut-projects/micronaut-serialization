import { Serdeable } from "java:io.micronaut.serde.annotation";
import { ProtoField, ProtoType } from "java:io.micronaut.serde.protobuf.annotation";
import type { int, long } from "micronaut";
import { Coordinates } from "./Coordinates";

// tag::clazz[]
@Serdeable
export class SensorReading {
    constructor(
        @ProtoField(1) readonly deviceId: string,
        @ProtoField(2) readonly recordedAt: long,
        @ProtoField({ value: 3, type: ProtoType.SINT32 }) readonly temperatureMilliCelsius: int, // <1>
        @ProtoField(4) readonly signalStrengths: int[],                                          // <2>
        @ProtoField(5) readonly location: Coordinates | null,                                    // <3>
        @ProtoField(6) readonly batteryLow: boolean
    ) {
    }
}
// end::clazz[]
