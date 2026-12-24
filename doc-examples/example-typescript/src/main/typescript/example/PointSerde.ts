import type { Argument } from "java:io.micronaut.core.type";
import type { Decoder, Deserializer, Encoder, Serializer } from "java:io.micronaut.serde";
import { Serde } from "java:io.micronaut.serde";
import { Singleton } from "java:jakarta.inject";
import { Point } from "./Point";

@Singleton // <1>
export class PointSerde implements Serde.Required<Point> { // <2>

    deserialize(decoder: Decoder, context: Deserializer.DecoderContext, type: Argument<Point>): Point {
        const array = decoder.decodeArray(); // <3>
        const x = array.decodeInt();
        const y = array.decodeInt();
        array.finishStructure();
        return Point.valueOf(x, y); // <4>
    }

    serialize(encoder: Encoder, context: Serializer.EncoderContext, type: Argument<Point>, value: Point): void {
        if (value === null) {
            throw new TypeError("Point cannot be null"); // <5>
        }
        const [x, y] = value.coords();
        const array = encoder.encodeArray(type); // <6>
        array.encodeInt(x);
        array.encodeInt(y);
        array.finishStructure();
    }
}
