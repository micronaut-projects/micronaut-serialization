package example

import io.micronaut.serde.{PropertyFilter, Serializer}
import jakarta.inject.{Named, Singleton}

@Singleton
@Named("person-filter") // <1>
class PersonFilter extends PropertyFilter:

  override def shouldInclude(
      encoderContext: Serializer.EncoderContext,
      propertySerializer: Serializer[Object],
      bean: Object,
      propertyName: String,
      propertyValue: Object
  ): Boolean =
    (bean, propertyName) match
      case (person: Person, "name")          => person.preferredName.isEmpty // <2>
      case (person: Person, "preferredName") => person.preferredName.isDefined
      case _                                 => true
