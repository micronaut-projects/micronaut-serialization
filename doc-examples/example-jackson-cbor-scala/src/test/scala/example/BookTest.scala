package example

import io.micronaut.serde.cbor.CborObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class BookTest(cborObjectMapper: CborObjectMapper):

  @Test
  def testWriteReadBook(): Unit =
    val bytes = cborObjectMapper.writeValueAsBytes(Book("The Stand", 50))
    // CBOR map major type, not JSON text
    assertEquals(0xa0, bytes.head & 0xe0)

    val book = cborObjectMapper.readValue(bytes, classOf[Book])
    assertEquals(Book("The Stand", 50), book)
