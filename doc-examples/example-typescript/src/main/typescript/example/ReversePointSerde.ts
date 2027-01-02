import { Secondary } from "java:io.micronaut.context.annotation";
import type { Argument } from "java:io.micronaut.core.type";
import type { Decoder, Deserializer, Encoder, Serializer } from "java:io.micronaut.serde";
import { Serde } from "java:io.micronaut.serde";
import { Singleton } from "java:jakarta.inject";
import { Point } from "./Point";

@Singleton
@Secondary // <1>
export class ReversePointSerde implements Serde.Required<Point> {

    deserialize(decoder: Decoder, context: Deserializer.DecoderContext, type: Argument<Point>): Point {
        const array = decoder.decodeArray();
        const y = array.decodeInt(); // <2>
        const x = array.decodeInt();
        array.finishStructure();
        return Point.valueOf(x, y);
    }

    serialize(encoder: Encoder, context: Serializer.EncoderContext, type: Argument<Point>, value: Point): void {
        if (value === null) {
            throw new TypeError("Point cannot be null");
        }
        const [x, y] = value.coords();
        const array = encoder.encodeArray(type);
        array.encodeInt(y); // <3>
        array.encodeInt(x);
        array.finishStructure();
    }
}
