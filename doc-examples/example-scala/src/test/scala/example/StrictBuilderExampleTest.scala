package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertThrows, assertTrue}
import org.junit.jupiter.api.Test

@MicronautTest
class StrictBuilderExampleTest(objectMapper: ObjectMapper):

  @Test
  def testDefaultValueIsAppliedForAMissingProperty(): Unit =
    val request = objectMapper.readValue("""{"service":"checkout"}""", classOf[ReleaseRequest])

    assertEquals("checkout", request.service)
    assertEquals("platform", request.owner)
    assertEquals(None, request.notes)

  @Test
  def testMissingRequiredPropertyIsRejected(): Unit =
    val e = assertThrows(
      classOf[SerdeException],
      () => objectMapper.readValue("""{"owner":"growth"}""", classOf[ReleaseRequest])
    )

    assertTrue(e.getMessage.contains("Required property"))
