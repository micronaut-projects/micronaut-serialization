import { ProtobufMapper } from "java:io.micronaut.serde.protobuf";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { AsInt32, AsSint32 } from "./Temperature";

@MicronautTest({ startApplication: false })
export class WireRepresentationTest {

    constructor(private readonly protobufMapper: ProtobufMapper) {
    }

    // tag::negative[]
    @Test
    sint32IsFarCheaperForNegativeValues(): void {
        const belowFreezing = -4250;

        const int32Bytes = this.protobufMapper.writeValueAsBytes(new AsInt32(belowFreezing)).length;
        const sint32Bytes = this.protobufMapper.writeValueAsBytes(new AsSint32(belowFreezing)).length;

        Assertions.assertEquals(11, int32Bytes); // <1>
        Assertions.assertEquals(3, sint32Bytes); // <2>
    }
    // end::negative[]

    @Test
    sint32CanCostMoreForPositiveValues(): void {
        const aboveFreezing = 64;

        Assertions.assertEquals(2, this.protobufMapper.writeValueAsBytes(new AsInt32(aboveFreezing)).length);
        Assertions.assertEquals(3, this.protobufMapper.writeValueAsBytes(new AsSint32(aboveFreezing)).length);
    }
}
