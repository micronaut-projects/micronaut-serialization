package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable // <1>
case class Book(title: String, quantity: Int)
