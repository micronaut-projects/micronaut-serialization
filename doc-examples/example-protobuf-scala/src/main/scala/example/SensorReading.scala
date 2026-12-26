package example

import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.protobuf.annotation.{ProtoField, ProtoType}

import java.util

// tag::clazz[]
@Serdeable
case class SensorReading(
    @ProtoField(value = 1) deviceId: String = "",
    @ProtoField(value = 2) recordedAt: Long,
    @ProtoField(value = 3, `type` = ProtoType.SINT32) temperatureMilliCelsius: Int, // <1>
    @ProtoField(value = 4) signalStrengths: util.List[Int] = util.List.of(), // <2>
    @ProtoField(value = 5) location: Option[Coordinates] = None, // <3>
    @ProtoField(value = 6) batteryLow: Boolean = false
)
// end::clazz[]
