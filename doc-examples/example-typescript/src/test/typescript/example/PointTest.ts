import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Point } from "./Point";

@MicronautTest
export class PointTest {

    @Test
    testWriteReadPoint(objectMapper: ObjectMapper): void {
        const result = objectMapper.writeValueAsString(Point.valueOf(50, 100));
        const point = objectMapper.readValue(result, Point);

        Assertions.assertNotNull(point);
        const [x, y] = point!.coords();
        Assertions.assertEquals(50, x);
        Assertions.assertEquals(100, y);
    }
}
