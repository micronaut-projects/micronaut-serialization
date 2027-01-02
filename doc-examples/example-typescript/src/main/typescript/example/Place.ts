import { Serdeable } from "java:io.micronaut.serde.annotation";
import { Point } from "./Point";
import { ReversePointSerde } from "./ReversePointSerde";

@Serdeable
export class Place {
    constructor(
        @Serdeable.Serializable({ using: ReversePointSerde }) // <1>
        @Serdeable.Deserializable({ using: ReversePointSerde }) // <2>
        readonly point: Point,

        @Serdeable.Serializable({ using: ReversePointSerde })
        readonly pointCustomSer: Point,

        @Serdeable.Deserializable({ using: ReversePointSerde })
        readonly pointCustomDes: Point
    ) {
    }
}
