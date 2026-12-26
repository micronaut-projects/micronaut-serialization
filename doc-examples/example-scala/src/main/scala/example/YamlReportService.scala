package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.yaml.YamlObjectMapper
import jakarta.inject.{Named, Singleton}

@Singleton
class YamlReportService(@Named(YamlObjectMapper.YAML) val yamlMapper: ObjectMapper)
