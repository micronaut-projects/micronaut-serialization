package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class PersonFilterTest(objectMapper: ObjectMapper):

  @Test
  def testWritePersonWithoutPreferredName(): Unit =
    val result = objectMapper.writeValueAsString(Person("Adam"))
    assertEquals("""{"name":"Adam"}""", result)

  @Test
  def testWritePersonWithPreferredName(): Unit =
    val result = objectMapper.writeValueAsString(Person("Adam", Some("Ad")))
    assertEquals("""{"preferredName":"Ad"}""", result)
