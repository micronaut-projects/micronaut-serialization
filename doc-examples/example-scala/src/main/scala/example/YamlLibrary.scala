package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class YamlLibrary(name: String, books: List[String])
