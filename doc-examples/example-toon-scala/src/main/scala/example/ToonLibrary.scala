package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class ToonLibrary(name: String, books: List[ToonBook])
