package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class Location(features: Map[Feature, Point])
