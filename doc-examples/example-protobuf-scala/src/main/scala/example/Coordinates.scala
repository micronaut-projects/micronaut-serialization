package example

import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.protobuf.annotation.{ProtoField, ProtoType}

// tag::clazz[]
@Serdeable
case class Coordinates(
    @ProtoField(value = 1, `type` = ProtoType.SFIXED32) latitudeMicros: Int, // <1>
    @ProtoField(value = 2, `type` = ProtoType.SFIXED32) longitudeMicros: Int
)
// end::clazz[]
