package example

import io.micronaut.context.annotation.Requires
import jakarta.annotation.Priority
import jakarta.inject.Singleton
import jakarta.json.bind.serializer.{DeserializationContext, JsonbDeserializer}
import jakarta.json.stream.JsonParser

import java.lang.reflect.Type

@Singleton
@Requires(property = "spec.name", value = "jsonb-extension-beans")
@Priority(10)
class ColorDeserializer extends JsonbDeserializer[Color]:

  override def deserialize(parser: JsonParser, ctx: DeserializationContext, rtType: Type): Color =
    while parser.hasNext do
      if parser.next() == JsonParser.Event.VALUE_STRING then
        return Color(parser.getString.substring(1))
    throw IllegalStateException("Expected a JSON string")
