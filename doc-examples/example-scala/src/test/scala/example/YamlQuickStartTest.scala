package example

import io.micronaut.context.ApplicationContext
import io.micronaut.core.`type`.Argument
import io.micronaut.serde.yaml.YamlObjectMapper
import org.junit.jupiter.api.Assertions.{assertEquals, assertNull}
import org.junit.jupiter.api.Test

import scala.jdk.CollectionConverters.*
import scala.util.Using

class YamlQuickStartTest:

  @Test
  def testWriteAndReadYaml(): Unit =
    Using.resource(ApplicationContext.run()): context =>
      val yamlMapper = context.getBean(classOf[YamlObjectMapper])
      val library = YamlLibrary("City Library", List("The Stand", "VALIS"))

      val yaml = yamlMapper.writeValueAsString(library)

      assertEquals("name: City Library\nbooks:\n- The Stand\n- VALIS\n", yaml)
      assertEquals(library, yamlMapper.readValue(yaml, classOf[YamlLibrary]))

  @Test
  def testReadFeatures(): Unit =
    assertEquals("yes", readKey("key: yes\n"))
    assertEquals(true, readKey(
      "key: yes\n",
      "micronaut.serde.format.yaml.read-features.boolean-as-strings" -> false
    ))

    assertNull(readKey("key:\n"))
    assertEquals("", readKey(
      "key:\n",
      "micronaut.serde.format.yaml.read-features.empty-string-as-null" -> false
    ))

  @Test
  def testScalarWriteFeatures(): Unit =
    assertEquals("text: \"hello world\"\n", write(
      Map("text" -> "hello world"),
      "micronaut.serde.format.yaml.write-features.minimize-quotes" -> false
    ))
    assertEquals("text: |-\n  Hello\n  World\n", write(
      Map("text" -> "Hello\nWorld"),
      "micronaut.serde.format.yaml.write-features.minimize-quotes" -> false,
      "micronaut.serde.format.yaml.write-features.literal-block-style" -> true
    ))

    val longText = ("1234567890 " * 9).trim
    assertEquals(s"- \"$longText\"\n", write(
      List(longText),
      "micronaut.serde.format.yaml.write-features.minimize-quotes" -> false,
      "micronaut.serde.format.yaml.write-features.split-lines" -> false
    ))

    assertEquals("value: NaN\n", write(
      Map("value" -> Double.NaN),
      "micronaut.serde.format.yaml.write-features.use-yaml-nonfinite-notation" -> false
    ))

  @Test
  def testLayoutWriteFeatures(): Unit =
    assertEquals("{values: [A, B]}\n", write(
      Map("values" -> List("A", "B")),
      "micronaut.serde.format.yaml.write-features.write-style" -> "FLOW"
    ))
    assertEquals("outer:\n    key: value\n", write(
      Map("outer" -> Map("key" -> "value")),
      "micronaut.serde.format.yaml.write-features.indent" -> 4
    ))
    assertEquals("---\nkey: value\n...\n", write(
      Map("key" -> "value"),
      "micronaut.serde.format.yaml.write-features.explicit-start" -> true,
      "micronaut.serde.format.yaml.write-features.explicit-end" -> true
    ))
    assertEquals("---\n{\n  ? \"key\"\n  : \"value\",\n}\n", write(
      Map("key" -> "value"),
      "micronaut.serde.format.yaml.write-features.canonical-output" -> true
    ))
    assertEquals("values:\n - A\n - B\n", write(
      Map("values" -> List("A", "B")),
      "micronaut.serde.format.yaml.write-features.indent-arrays" -> true
    ))
    assertEquals("values:\n  - A\n  - B\n", write(
      Map("values" -> List("A", "B")),
      "micronaut.serde.format.yaml.write-features.indent-arrays-with-indicator" -> true
    ))

    val longKey = "a" * 129
    assertEquals(s"$longKey: value\n", write(
      Map(longKey -> "value"),
      "micronaut.serde.format.yaml.write-features.allow-long-keys" -> true
    ))

  private def write(value: Any, properties: (String, Any)*): String =
    withMapper(properties)(_.writeValueAsString(value))

  private def readKey(yaml: String, properties: (String, Any)*): Any =
    withMapper(properties): mapper =>
      mapper.readValue(yaml, Argument.mapOf(classOf[String], classOf[Object])).get("key")

  private def withMapper[T](properties: Seq[(String, Any)])(use: YamlObjectMapper => T): T =
    val configuration = properties.toMap.asJava.asInstanceOf[java.util.Map[String, Object]]
    Using.resource(ApplicationContext.run(configuration)): context =>
      use(context.getBean(classOf[YamlObjectMapper]))
