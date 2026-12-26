package example

import io.micronaut.serde.annotation.Serdeable
import jakarta.json.bind.annotation.JsonbProperty

@Serdeable // <1>
case class Book(
    title: String,
    @JsonbProperty("qty") quantity: Int // <2>
)
