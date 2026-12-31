package example

import io.micronaut.runtime.Micronaut
import io.micronaut.serde.annotation.SerdeImport

@SerdeImport(
  value = classOf[Product],
  mixin = classOf[ProductMixin]
) // <1>
class Application

object Application:
  def main(args: Array[String]): Unit =
    Micronaut.run(classOf[Application], args*)
