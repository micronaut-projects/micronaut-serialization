package example

import io.micronaut.context.ApplicationContext
import io.micronaut.serde.toon.ToonMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

import scala.util.Using

class ToonQuickStartTest:

  @Test
  def testWriteAndReadToon(): Unit =
    Using.resource(ApplicationContext.run()): context =>
      val toonMapper = context.getBean(classOf[ToonMapper])
      val library = ToonLibrary(
        "City Library",
        List(
          ToonBook("The Stand", List("Stephen King")),
          ToonBook("VALIS", List("Philip K. Dick"))
        )
      )

      val toon = toonMapper.writeValueAsString(library)

      assertEquals(
        """name: City Library
          |books[2]:
          |  - title: The Stand
          |    authors[1]: Stephen King
          |  - title: VALIS
          |    authors[1]: Philip K. Dick""".stripMargin,
        toon
      )
      assertEquals(library, toonMapper.readValue(toon, classOf[ToonLibrary]))
