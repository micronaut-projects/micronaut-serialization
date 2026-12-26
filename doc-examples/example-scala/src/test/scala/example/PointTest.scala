package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class PointTest(objectMapper: ObjectMapper):

  @Test
  def testWriteReadPoint(): Unit =
    val result = objectMapper.writeValueAsString(Point.valueOf(50, 100))
    val point = objectMapper.readValue(result, classOf[Point])
    assertEquals((50, 100), point.coords)
