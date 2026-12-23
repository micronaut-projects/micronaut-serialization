package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class PlaceTest(objectMapper: ObjectMapper):

  @Test
  def testPlace(): Unit =
    val result = objectMapper.writeValueAsString(
      Place(Point.valueOf(50, 100), Point.valueOf(1, 2), Point.valueOf(3, 4))
    )
    val place = objectMapper.readValue(result, classOf[Place])
    assertEquals((50, 100), place.point.coords)
    assertEquals((2, 1), place.pointCustomSer.coords)
    assertEquals((4, 3), place.pointCustomDes.coords)
    assertEquals("""{"point":[100,50],"pointCustomSer":[2,1],"pointCustomDes":[3,4]}""", result)
