package example

import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.config.naming.{SnakeCaseStrategy, UpperCamelCaseStrategy}

@Serdeable.Serializable(naming = classOf[SnakeCaseStrategy]) // <1>
@Serdeable.Deserializable(naming = classOf[UpperCamelCaseStrategy]) // <2>
case class DirectionalContact(firstName: String, lastName: String)
