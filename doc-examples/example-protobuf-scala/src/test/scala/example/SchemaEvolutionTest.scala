package example

import io.micronaut.serde.protobuf.ProtobufMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertTrue}
import org.junit.jupiter.api.Test

import java.util

/** Field numbers, not names, are the contract. As long as numbers are never reused, a service can
  * add fields without waiting for its readers to catch up.
  */
@MicronautTest(startApplication = false)
class SchemaEvolutionTest(protobufMapper: ProtobufMapper):

  // tag::forward[]
  @Test
  def anOldReaderIgnoresFieldsItDoesNotKnow(): Unit =
    val current = SensorReadingTest.reading

    val payload = protobufMapper.writeValueAsBytes(current)
    val asOldReader = protobufMapper.readValue(payload, classOf[LegacyReading]) // <1>

    assertEquals("weather-station-7", asOldReader.deviceId)
    assertEquals(-4250, asOldReader.temperatureMilliCelsius)
  // end::forward[]

  // tag::backward[]
  @Test
  def aNewReaderToleratesFieldsThatAreNotThereYet(): Unit =
    val old = LegacyReading("weather-station-7", 1787000000000L, -4250)

    val payload = protobufMapper.writeValueAsBytes(old)
    val asNewReader = protobufMapper.readValue(payload, classOf[SensorReading]) // <1>

    assertEquals(-4250, asNewReader.temperatureMilliCelsius)
    assertEquals(None, asNewReader.location)
    assertTrue(asNewReader.signalStrengths.isEmpty)
    assertFalse(asNewReader.batteryLow)
  // end::backward[]

  @Test
  def repeatedValuesSurviveTheRoundTrip(): Unit =
    val reading = SensorReadingTest.reading
    val decoded = protobufMapper.readValue(protobufMapper.writeValueAsBytes(reading), classOf[SensorReading])
    assertEquals(util.List.of(-71, -68, -74), decoded.signalStrengths)
