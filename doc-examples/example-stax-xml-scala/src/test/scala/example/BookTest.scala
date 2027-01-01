package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.xml.XmlObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Named
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class BookTest(@Named(XmlObjectMapper.XML_MAPPER_NAME) xmlMapper: ObjectMapper):

  @Test
  def testWriteReadBook(): Unit =
    val input = Book("978-0307743688", "The Stand", List("Stephen King"))
    val result = xmlMapper.writeValueAsString(input)

    assertEquals(
      """<book isbn="978-0307743688"><title>The Stand</title><authors><author>Stephen King</author></authors></book>""",
      result
    )
    assertEquals(input, xmlMapper.readValue(result, classOf[Book]))

  @Test
  def testWriteReadJaxbBook(): Unit =
    val input = JaxbBook()
    input.isbn = "978-0307743688"
    input.title = "The Stand"
    input.authors = List("Stephen King")

    val result = xmlMapper.writeValueAsString(input)

    assertEquals(
      """<book isbn="978-0307743688"><title>The Stand</title><subtitle xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:nil="true"></subtitle><author>Stephen King</author></book>""",
      result
    )

    val book = xmlMapper.readValue(result, classOf[JaxbBook])
    assertEquals(input.isbn, book.isbn)
    assertEquals(input.title, book.title)
    assertEquals("Untitled", book.subtitle)
    assertEquals(input.authors, book.authors)
