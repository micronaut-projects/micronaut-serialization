package example

import io.micronaut.http.annotation.{Body, Controller, Post}
import io.micronaut.serde.cbor.CborMediaTypes

@Controller("/books")
class BookController:

  @Post(processes = Array(CborMediaTypes.APPLICATION_CBOR))
  def save(@Body book: Book): Book = book
