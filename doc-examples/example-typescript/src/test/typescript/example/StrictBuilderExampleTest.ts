import { Argument } from "java:io.micronaut.core.type";
import { ObjectMapper } from "java:io.micronaut.serde";
import { SerdeException } from "java:io.micronaut.serde.exceptions";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { ReleaseRequest } from "./ReleaseRequest";

@MicronautTest
export class StrictBuilderExampleTest {

    @Test
    testDefaultValueIsAppliedForAMissingProperty(objectMapper: ObjectMapper): void {
        const request = objectMapper.readValue('{"service":"checkout"}', Argument.of(ReleaseRequest))!;

        Assertions.assertEquals("checkout", request.service);
        Assertions.assertEquals("platform", request.owner);
        Assertions.assertNull(request.notes);
    }

    @Test
    testMissingRequiredPropertyIsRejected(objectMapper: ObjectMapper): void {
        const e = Assertions.assertThrows(SerdeException, () => {
            objectMapper.readValue('{"owner":"growth"}', Argument.of(ReleaseRequest));
        });

        Assertions.assertTrue(e.getMessage()!.includes("Required property"));
    }
}
