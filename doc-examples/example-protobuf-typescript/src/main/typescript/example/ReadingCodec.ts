import { ProtobufMapper } from "java:io.micronaut.serde.protobuf";
import { Singleton } from "java:jakarta.inject";
import type { bytes } from "micronaut";
import { SensorReading } from "./SensorReading";

// tag::clazz[]
@Singleton
export class ReadingCodec {

    constructor(private readonly protobufMapper: ProtobufMapper) { // <1>
    }

    encode(reading: SensorReading): bytes {
        return this.protobufMapper.writeValueAsBytes(reading);
    }

    decode(payload: bytes): SensorReading {
        return this.protobufMapper.readValue(payload, SensorReading)!;
    }
}
// end::clazz[]
