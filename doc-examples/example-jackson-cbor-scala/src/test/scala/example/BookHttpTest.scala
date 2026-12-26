package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class BookHttpTest(client: BookClient):

  @Test
  def cborHttpRoundTrip(): Unit =
    val saved = client.save(Book("The Stand", 50))
    assertEquals(Book("The Stand", 50), saved)
