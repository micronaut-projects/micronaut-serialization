package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class Color(value: String)
