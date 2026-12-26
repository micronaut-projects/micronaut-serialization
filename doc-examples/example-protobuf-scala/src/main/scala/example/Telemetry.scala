package example

import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.protobuf.annotation.{ProtoField, ProtoType}

// tag::clazz[]
@Serdeable
case class Telemetry(
    deviceId: String = "", // <1>
    recordedAt: Long,
    @ProtoField(`type` = ProtoType.SINT32) temperatureMilliCelsius: Int
)
// end::clazz[]
