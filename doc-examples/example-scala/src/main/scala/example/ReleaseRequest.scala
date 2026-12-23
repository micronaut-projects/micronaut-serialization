package example

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable

@Serdeable
@Introspected(builder = new Introspected.IntrospectionBuilder(builderClass = classOf[ReleaseRequest.Builder]))
class ReleaseRequest private (
    @JsonProperty(required = true) val service: String, // <1>
    @JsonProperty(defaultValue = "platform") val owner: String, // <2>
    val notes: Option[String] // <3>
)

object ReleaseRequest:
  final class Builder:
    private var service: String = null
    private var owner: String = null
    private var notes: Option[String] = None

    def service(service: String): Builder =
      this.service = service
      this

    def owner(owner: String): Builder =
      this.owner = owner
      this

    def notes(notes: String): Builder =
      this.notes = Option(notes)
      this

    def build(): ReleaseRequest = new ReleaseRequest(service, owner, notes)
