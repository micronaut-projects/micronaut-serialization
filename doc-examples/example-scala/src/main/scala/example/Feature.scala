package example

import io.micronaut.core.convert.{ConversionContext, TypeConverter}
import jakarta.inject.Singleton

import java.util.Optional

case class Feature(name: String):
  override def toString: String = name // <1>

object Feature:
  @Singleton
  class FeatureConverter extends TypeConverter[String, Feature]: // <2>
    override def convert(
        value: String,
        targetType: Class[Feature],
        context: ConversionContext
    ): Optional[Feature] =
      Optional.of(Feature(value))
