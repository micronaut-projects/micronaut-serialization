package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class ToonBook(title: String, authors: List[String])
