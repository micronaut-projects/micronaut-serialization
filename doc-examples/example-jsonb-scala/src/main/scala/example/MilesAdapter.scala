package example

import io.micronaut.context.annotation.Requires
import jakarta.annotation.Priority
import jakarta.inject.Singleton
import jakarta.json.bind.adapter.JsonbAdapter

@Singleton
@Requires(property = "spec.name", value = "jsonb-extension-beans")
@Priority(10)
class MilesAdapter extends JsonbAdapter[Miles, String]:

  override def adaptToJson(miles: Miles): String = s"${miles.value} mi"

  override def adaptFromJson(json: String): Miles = Miles(json.stripSuffix(" mi").toInt)
