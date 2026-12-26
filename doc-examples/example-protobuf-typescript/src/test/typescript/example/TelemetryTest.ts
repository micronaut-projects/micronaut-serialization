import { ProtobufMapper } from "java:io.micronaut.serde.protobuf";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { LegacyReading } from "./LegacyReading";
import { Telemetry } from "./Telemetry";

@MicronautTest({ startApplication: false })
export class TelemetryTest {

    constructor(private readonly protobufMapper: ProtobufMapper) {
    }

    @Test
    isNumberedByDeclarationOrder(): void {
        const telemetry = new Telemetry("weather-station-7", 1787000000000, -4250);

        const payload = this.protobufMapper.writeValueAsBytes(telemetry);

        Assertions.assertEquals(JSON.stringify(telemetry), JSON.stringify(this.protobufMapper.readValue(payload, Telemetry)));
        // the same bytes as declaring 1, 2 and 3 by hand
        const numbered = this.protobufMapper.writeValueAsBytes(new LegacyReading("weather-station-7", 1787000000000, -4250));
        Assertions.assertEquals([...numbered].join(), [...payload].join());
    }
}
