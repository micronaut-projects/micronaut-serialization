package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class Place(
    @Serdeable.Serializable(`using` = classOf[ReversePointSerde]) // <1>
    @Serdeable.Deserializable(`using` = classOf[ReversePointSerde]) // <2>
    point: Point,
    @Serdeable.Serializable(`using` = classOf[ReversePointSerde])
    pointCustomSer: Point,
    @Serdeable.Deserializable(`using` = classOf[ReversePointSerde])
    pointCustomDes: Point
)
