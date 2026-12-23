package example

import io.micronaut.core.`type`.Argument
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class BookTest(objectMapper: ObjectMapper):

  @Test
  def testWriteReadBook(): Unit =
    val result = objectMapper.writeValueAsString(Book("The Stand", 50))
    assertEquals("""{"title":"The Stand","qty":50}""", result)

    val book = objectMapper.readValue("""{"title":"The Stand","qty":50}""", classOf[Book])
    assertEquals("The Stand", book.title)
    assertEquals(50, book.quantity)

  @Test
  def testListOfBooks(): Unit =
    val result = objectMapper.writeValueAsString(
      List(Book("The Stand", 50), Book("Godfather", 10), Book("VALIS", 100))
    )

    val books = objectMapper.readValue(result, Argument.of(classOf[List[Book]], classOf[Book]))
    assertEquals(3, books.size)
    assertEquals(Book("The Stand", 50), books.head)

  @Test
  def testMapOfBooks(): Unit =
    val result = objectMapper.writeValueAsString(
      Map(
        "myBook" -> Book("The Stand", 50),
        "hisBook" -> Book("Godfather", 10),
        "herBook" -> Book("VALIS", 100)
      )
    )

    val books = objectMapper.readValue(
      result,
      Argument.of(classOf[Map[String, Book]], classOf[String], classOf[Book])
    )
    assertEquals(3, books.size)
    assertEquals(Book("VALIS", 100), books("herBook"))

  @Test
  def testBoxOfBook(): Unit =
    val result = objectMapper.writeValueAsString(BookTest.Box(Book("The Stand", 50)))

    val box = objectMapper.readValue(result, Argument.of(classOf[BookTest.Box[Book]], classOf[Book]))
    assertEquals(Book("The Stand", 50), box.item)

object BookTest:
  @Serdeable
  case class Box[I](item: I)
