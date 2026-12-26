package example

import io.micronaut.http.annotation.{Body, Post}
import io.micronaut.http.client.annotation.Client
import io.micronaut.serde.cbor.CborMediaTypes

@Client("/books")
trait BookClient:

  @Post(processes = Array(CborMediaTypes.APPLICATION_CBOR))
  def save(@Body book: Book): Book
