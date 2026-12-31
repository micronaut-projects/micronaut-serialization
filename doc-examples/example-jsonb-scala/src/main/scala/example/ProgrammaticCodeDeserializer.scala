package example

import jakarta.json.bind.serializer.{DeserializationContext, JsonbDeserializer}
import jakarta.json.stream.JsonParser

import java.lang.reflect.Type

class ProgrammaticCodeDeserializer extends JsonbDeserializer[ProgrammaticCode]:

  override def deserialize(parser: JsonParser, ctx: DeserializationContext, rtType: Type): ProgrammaticCode =
    while parser.hasNext do
      if parser.next() == JsonParser.Event.VALUE_STRING then
        return ProgrammaticCode(parser.getString.substring(5))
    throw IllegalStateException("Expected a JSON string")
