package example

import io.micronaut.http.annotation.{Body, Controller, Post}
import io.micronaut.serde.yaml.YamlMediaTypes

@Controller
class YamlBookController:

  @Post(uri = "/books", processes = Array(YamlMediaTypes.APPLICATION_YAML))
  def save(@Body book: Book): Book = book
