package example

import io.micronaut.serde.protobuf.ProtobufMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertArrayEquals, assertEquals}
import org.junit.jupiter.api.Test

/** A message that names no positions is numbered by declaration order, and a property can still
  * choose its wire representation without choosing its number.
  */
@MicronautTest(startApplication = false)
class TelemetryTest(protobufMapper: ProtobufMapper):

  @Test
  def isNumberedByDeclarationOrder(): Unit =
    val telemetry = Telemetry("weather-station-7", 1787000000000L, -4250)

    val payload = protobufMapper.writeValueAsBytes(telemetry)

    assertEquals(telemetry, protobufMapper.readValue(payload, classOf[Telemetry]))
    // the same bytes as declaring 1, 2 and 3 by hand
    assertArrayEquals(
      protobufMapper.writeValueAsBytes(LegacyReading("weather-station-7", 1787000000000L, -4250)),
      payload
    )

  @Test
  def readsBackDefaultValues(): Unit =
    val defaults = Telemetry("", 0L, 0)

    assertEquals(defaults, protobufMapper.readValue(protobufMapper.writeValueAsBytes(defaults), classOf[Telemetry]))
