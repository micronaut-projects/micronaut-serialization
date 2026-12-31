package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class DirectionalNamingTest(objectMapper: ObjectMapper):

  @Test
  def testDirectionalNaming(): Unit =
    val json = objectMapper.writeValueAsString(DirectionalContact("John", "Doe"))

    assertEquals("""{"first_name":"John","last_name":"Doe"}""", json)

    val contact = objectMapper.readValue(
      """{"FirstName":"Jane","LastName":"Smith"}""",
      classOf[DirectionalContact]
    )

    assertEquals(DirectionalContact("Jane", "Smith"), contact)
