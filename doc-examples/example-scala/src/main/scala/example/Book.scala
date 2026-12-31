package example

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable

@Serdeable // <1>
case class Book(
    title: String,
    @JsonProperty("qty") quantity: Int // <2>
)
