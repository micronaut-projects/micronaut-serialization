package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class BookTest(objectMapper: ObjectMapper):

  @Test
  def testWriteReadBook(): Unit =
    val result = objectMapper.writeValueAsString(Book("The Stand", 50))

    val book = objectMapper.readValue(result, classOf[Book])
    assertEquals(Book("The Stand", 50), book)
