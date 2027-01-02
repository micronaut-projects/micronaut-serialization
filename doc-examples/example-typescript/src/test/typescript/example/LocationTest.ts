import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Feature } from "./Feature";
import { Location } from "./Location";
import { Point } from "./Point";

@MicronautTest
export class LocationTest {

    @Test
    testLocation(objectMapper: ObjectMapper): void {
        const features = new Map([[new Feature("Tree"), Point.valueOf(100, 50)]]);

        const result = objectMapper.writeValueAsString(new Location(features));
        Assertions.assertEquals('{"features":{"Tree":[100,50]}}', result);

        const location = objectMapper.readValue(result, Location)!;
        Assertions.assertEquals(1, location.features.size);
        const [feature] = location.features.keys();
        Assertions.assertEquals("Tree", feature!.name);
    }
}
