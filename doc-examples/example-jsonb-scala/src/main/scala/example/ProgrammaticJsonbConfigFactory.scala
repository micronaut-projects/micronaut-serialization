package example

import io.micronaut.context.annotation.{Factory, Requires}
import jakarta.inject.Singleton
import jakarta.json.bind.JsonbConfig

@Factory
@Requires(property = "spec.name", value = "jsonb-programmatic-config")
class ProgrammaticJsonbConfigFactory:

  @Singleton
  def jsonbConfig(): JsonbConfig =
    JsonbConfig()
      .withSerializers(ProgrammaticCodeSerializer())
      .withDeserializers(ProgrammaticCodeDeserializer())
