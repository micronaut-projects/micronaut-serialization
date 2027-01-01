package example

import io.micronaut.serde.protobuf.ProtobufMapper
import jakarta.inject.Singleton

// tag::clazz[]
@Singleton
class ReadingCodec(protobufMapper: ProtobufMapper): // <1>

  def encode(reading: SensorReading): Array[Byte] =
    protobufMapper.writeValueAsBytes(reading)

  def decode(payload: Array[Byte]): SensorReading =
    protobufMapper.readValue(payload, classOf[SensorReading])
// end::clazz[]
