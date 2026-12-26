package example

import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.protobuf.annotation.{ProtoField, ProtoType}

// tag::clazz[]
@Serdeable
case class LegacyReading(
    @ProtoField(value = 1) deviceId: String = "",
    @ProtoField(value = 2) recordedAt: Long,
    @ProtoField(value = 3, `type` = ProtoType.SINT32) temperatureMilliCelsius: Int
)
// end::clazz[]
