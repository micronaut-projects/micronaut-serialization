package example

import io.micronaut.context.annotation.Requires
import jakarta.annotation.Priority
import jakarta.inject.Singleton
import jakarta.json.bind.serializer.{JsonbSerializer, SerializationContext}
import jakarta.json.stream.JsonGenerator

@Singleton
@Requires(property = "spec.name", value = "jsonb-extension-beans")
@Priority(10)
class ColorSerializer extends JsonbSerializer[Color]:

  override def serialize(color: Color, generator: JsonGenerator, ctx: SerializationContext): Unit =
    generator.write(s"#${color.value}")
