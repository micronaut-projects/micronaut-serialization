import { JsonMapper } from "java:io.micronaut.json";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { ReadingCodec } from "./ReadingCodec";
import { reading } from "./readings";

@MicronautTest({ startApplication: false })
export class SensorReadingTest {

    constructor(private readonly codec: ReadingCodec, private readonly jsonMapper: JsonMapper) {
    }

    // tag::roundTrip[]
    @Test
    readsBackWhatItWrote(): void {
        const written = reading();

        const payload = this.codec.encode(written);

        Assertions.assertEquals(JSON.stringify(written), JSON.stringify(this.codec.decode(payload)));
    }
    // end::roundTrip[]

    // tag::size[]
    @Test
    isSubstantiallySmallerThanJson(): void {
        const written = reading();

        const protobufBytes = this.codec.encode(written).length;
        const jsonBytes = this.jsonMapper.writeValueAsBytes(written).length;

        Assertions.assertEquals(73, protobufBytes);      // <1>
        Assertions.assertTrue(protobufBytes * 2 < jsonBytes, // <2>
            `protobuf ${protobufBytes} bytes vs JSON ${jsonBytes} bytes`);
    }
    // end::size[]
}
