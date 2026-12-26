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
    assertEquals("""{"title": "The Stand", "qty": 50}""", result)

    val book = objectMapper.readValue("""{"title":"The Stand","qty":50}""", classOf[Book])
    assertEquals(Book("The Stand", 50), book)
