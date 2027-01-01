package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertInstanceOf}
import org.junit.jupiter.api.Test

@MicronautTest
class LocationTest(objectMapper: ObjectMapper):

  @Test
  def testLocation(): Unit =
    val result = objectMapper.writeValueAsString(
      Location(Map(Feature("Tree") -> Point.valueOf(100, 50)))
    )
    val location = objectMapper.readValue(result, classOf[Location])
    assertEquals(1, location.features.size)
    // Read the key as Object, because the compiler would insert a cast that hides a key of the wrong type
    assertInstanceOf(classOf[Feature], location.features.keySet.head: Any)
    assertEquals((100, 50), location.features(Feature("Tree")).coords)
