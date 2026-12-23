package example

import io.micronaut.json.JsonMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.Test

import java.util

@MicronautTest(startApplication = false)
class SensorReadingTest(codec: ReadingCodec, jsonMapper: JsonMapper):
  import SensorReadingTest.reading

  // tag::roundTrip[]
  @Test
  def readsBackWhatItWrote(): Unit =
    val payload = codec.encode(reading)

    assertEquals(reading, codec.decode(payload))
  // end::roundTrip[]

  // tag::size[]
  @Test
  def isSubstantiallySmallerThanJson(): Unit =
    val protobufBytes = codec.encode(reading).length
    val jsonBytes = jsonMapper.writeValueAsBytes(reading).length

    assertEquals(73, protobufBytes) // <1>
    assertTrue(protobufBytes * 2 < jsonBytes, s"protobuf $protobufBytes bytes vs JSON $jsonBytes bytes") // <2>
  // end::size[]

object SensorReadingTest:
  val reading: SensorReading = SensorReading(
    deviceId = "weather-station-7",
    recordedAt = 1787000000000L,
    temperatureMilliCelsius = -4250, // -4.25 °C
    signalStrengths = util.List.of(-71, -68, -74),
    location = Some(Coordinates(51507400, -127800)), // London, in microdegrees
    batteryLow = false
  )
