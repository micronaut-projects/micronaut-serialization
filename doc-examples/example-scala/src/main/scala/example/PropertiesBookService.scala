package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.properties.PropertiesMapper
import jakarta.inject.{Named, Singleton}

@Singleton
class PropertiesBookService(@Named(PropertiesMapper.NAME) val propertiesMapper: ObjectMapper)
