package example

import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.protobuf.annotation.{ProtoField, ProtoType}

/** The same value under the two representations protobuf offers for a signed 32-bit integer. */
object Temperature:

  // tag::clazz[]
  @Serdeable
  case class AsInt32(@ProtoField(value = 1) milliCelsius: Int)

  @Serdeable
  case class AsSint32(@ProtoField(value = 1, `type` = ProtoType.SINT32) milliCelsius: Int)
  // end::clazz[]
