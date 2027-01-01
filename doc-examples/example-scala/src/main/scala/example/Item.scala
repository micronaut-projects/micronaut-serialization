package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class Item(id: Int, name: String, count: Int)
