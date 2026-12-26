package example

import jakarta.json.bind.serializer.{JsonbSerializer, SerializationContext}
import jakarta.json.stream.JsonGenerator

class ProgrammaticCodeSerializer extends JsonbSerializer[ProgrammaticCode]:

  override def serialize(code: ProgrammaticCode, generator: JsonGenerator, ctx: SerializationContext): Unit =
    generator.write(s"code:${code.value}")
