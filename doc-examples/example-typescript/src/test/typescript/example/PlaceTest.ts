import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Place } from "./Place";
import { Point } from "./Point";

@MicronautTest
export class PlaceTest {

    @Test
    testPlace(objectMapper: ObjectMapper): void {
        const result = objectMapper.writeValueAsString(new Place(Point.valueOf(50, 100), Point.valueOf(1, 2), Point.valueOf(3, 4)));

        const place = objectMapper.readValue(result, Place)!;

        Assertions.assertEquals("50,100", place.point.coords().join());
        Assertions.assertEquals("2,1", place.pointCustomSer.coords().join());
        Assertions.assertEquals("4,3", place.pointCustomDes.coords().join());
        Assertions.assertEquals('{"point":[100,50],"pointCustomSer":[2,1],"pointCustomDes":[3,4]}', result);
    }
}
