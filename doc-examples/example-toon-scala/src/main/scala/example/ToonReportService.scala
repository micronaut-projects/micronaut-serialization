package example

import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.toon.ToonMapper
import jakarta.inject.{Named, Singleton}

@Singleton
class ToonReportService(@Named(ToonMapper.NAME) val toonMapper: ObjectMapper)
