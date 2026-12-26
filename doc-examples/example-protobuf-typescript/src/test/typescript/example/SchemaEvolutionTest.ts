import { ProtobufMapper } from "java:io.micronaut.serde.protobuf";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { LegacyReading } from "./LegacyReading";
import { reading } from "./readings";
import { SensorReading } from "./SensorReading";

@MicronautTest({ startApplication: false })
export class SchemaEvolutionTest {

    constructor(private readonly protobufMapper: ProtobufMapper) {
    }

    // tag::forward[]
    @Test
    anOldReaderIgnoresFieldsItDoesNotKnow(): void {
        const current = reading();
        const payload = this.protobufMapper.writeValueAsBytes(current);

        const asOldReader = this.protobufMapper.readValue(payload, LegacyReading)!; // <1>

        Assertions.assertEquals("weather-station-7", asOldReader.deviceId);
        Assertions.assertEquals(-4250, asOldReader.temperatureMilliCelsius);
    }
    // end::forward[]

    // tag::backward[]
    @Test
    aNewReaderToleratesFieldsThatAreNotThereYet(): void {
        const old = new LegacyReading("weather-station-7", 1787000000000, -4250);
        const payload = this.protobufMapper.writeValueAsBytes(old);

        const asNewReader = this.protobufMapper.readValue(payload, SensorReading)!; // <1>

        Assertions.assertEquals(-4250, asNewReader.temperatureMilliCelsius);
        Assertions.assertNull(asNewReader.location);
        Assertions.assertNull(asNewReader.signalStrengths);
        Assertions.assertFalse(asNewReader.batteryLow);
    }
    // end::backward[]

    @Test
    repeatedValuesSurviveTheRoundTrip(): void {
        const decoded = this.protobufMapper.readValue(this.protobufMapper.writeValueAsBytes(reading()), SensorReading)!;

        Assertions.assertEquals("-71,-68,-74", decoded.signalStrengths!.join());
    }
}
