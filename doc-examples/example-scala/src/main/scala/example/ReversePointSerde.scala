package example

import io.micronaut.context.annotation.Secondary
import io.micronaut.core.`type`.Argument
import io.micronaut.serde.{Decoder, Deserializer, Encoder, Serde, Serializer}
import jakarta.inject.Singleton

import java.util.Objects
import scala.util.Using

@Singleton
@Secondary // <1>
class ReversePointSerde extends Serde[Point]:

  override def deserialize(
      decoder: Decoder,
      context: Deserializer.DecoderContext,
      `type`: Argument[? >: Point]
  ): Point =
    Using.resource(decoder.decodeArray()): array =>
      val y = array.decodeInt() // <2>
      val x = array.decodeInt()
      Point.valueOf(x, y)

  override def serialize(
      encoder: Encoder,
      context: Serializer.EncoderContext,
      `type`: Argument[? <: Point],
      value: Point
  ): Unit =
    Objects.requireNonNull(value, "Point cannot be null")
    val (x, y) = value.coords
    Using.resource(encoder.encodeArray(`type`)): array =>
      array.encodeInt(y) // <3>
      array.encodeInt(x)
