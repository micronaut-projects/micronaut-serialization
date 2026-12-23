package example

import io.micronaut.core.`type`.Argument
import io.micronaut.serde.{Decoder, Deserializer, Encoder, Serde, Serializer}
import jakarta.inject.Singleton

import java.util.Objects
import scala.util.Using

@Singleton // <1>
class PointSerde extends Serde[Point]: // <2>

  override def deserialize(
      decoder: Decoder,
      context: Deserializer.DecoderContext,
      `type`: Argument[? >: Point]
  ): Point =
    Using.resource(decoder.decodeArray()): array => // <3>
      val x = array.decodeInt()
      val y = array.decodeInt()
      Point.valueOf(x, y) // <4>

  override def serialize(
      encoder: Encoder,
      context: Serializer.EncoderContext,
      `type`: Argument[? <: Point],
      value: Point
  ): Unit =
    Objects.requireNonNull(value, "Point cannot be null") // <5>
    val (x, y) = value.coords
    Using.resource(encoder.encodeArray(`type`)): array => // <6>
      array.encodeInt(x)
      array.encodeInt(y)
