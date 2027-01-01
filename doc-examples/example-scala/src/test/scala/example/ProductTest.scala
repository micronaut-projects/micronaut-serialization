package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class ProductTest(objectMapper: ObjectMapper):

  @Test
  def testSerDeser(): Unit =
    val result = objectMapper.writeValueAsString(Product("Apple", 10))
    assertEquals("""{"p_name":"Apple","p_quantity":10}""", result)

    val product = objectMapper.readValue(result, classOf[Product])
    assertEquals(Product("Apple", 10), product)
