package example

import io.micronaut.context.ApplicationContext
import io.micronaut.serde.jsonb.JsonbConfiguration
import jakarta.json.bind.Jsonb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

import scala.util.Using

class JsonbExtensionTest:

  @Test
  def jsonbExtensionBeansAreRegisteredInPriorityOrder(): Unit =
    withJsonb("jsonb-extension-beans"): jsonb =>
      assertEquals("\"#ff0000\"", jsonb.toJson(Color("ff0000")))
      assertEquals(Color("00ff00"), jsonb.fromJson("\"#00ff00\"", classOf[Color]))
      assertEquals("\"12 mi\"", jsonb.toJson(Miles(12)))
      assertEquals(Miles(15), jsonb.fromJson("\"15 mi\"", classOf[Miles]))

  @Test
  def jsonbExtensionsCanBeRegisteredProgrammatically(): Unit =
    withJsonb("jsonb-programmatic-config"): jsonb =>
      assertEquals("\"code:A1\"", jsonb.toJson(ProgrammaticCode("A1")))
      assertEquals(ProgrammaticCode("B2"), jsonb.fromJson("\"code:B2\"", classOf[ProgrammaticCode]))

  private def withJsonb(specName: String)(test: Jsonb => Unit): Unit =
    val configuration = java.util.Map.of[String, Object](
      "spec.name", specName,
      JsonbConfiguration.REFLECTION, JsonbConfiguration.Reflection.AUTO
    )
    Using.resource(ApplicationContext.run(configuration)): context =>
      test(context.getBean(classOf[Jsonb]))
