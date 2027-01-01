package example

import io.micronaut.serde.annotation.Serdeable
import org.bson.codecs.pojo.annotations.BsonProperty

@Serdeable // <1>
case class Book(
    title: String,
    @BsonProperty("qty") quantity: Int // <2>
)
