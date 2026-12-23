package example.form

import io.micronaut.context.annotation.{Property, Requires}
import io.micronaut.http.annotation.{Body, Consumes, Controller, Post, Status}
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.uri.UriBuilder
import io.micronaut.http.{HttpRequest, HttpStatus, MediaType}
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

import java.util.Optional

@Property(name = "spec.name", value = "FormTest")
@MicronautTest
class FormTest(@Client("/") httpClient: HttpClient):

  @Test
  def formWithPojoWorks(): Unit =
    assertEquals("client_credentials", post("pojo"))

  @Test
  def formWithMethodParamsWorks(): Unit =
    assertEquals("client_credentials", post("methodparameter"))

  private def post(path: String): String =
    val request = HttpRequest
      .POST(UriBuilder.of("/token").path(path).build(), java.util.Map.of("grant_type", "client_credentials"))
      .contentType(MediaType.APPLICATION_FORM_URLENCODED_TYPE)
      .accept(MediaType.TEXT_PLAIN_TYPE)
    httpClient.toBlocking.retrieve(request)

@Requires(property = "spec.name", value = "FormTest")
@Controller("/token")
class TokenController:

  @Consumes(Array(MediaType.APPLICATION_FORM_URLENCODED))
  @Post(uri = "/pojo", produces = Array(MediaType.TEXT_PLAIN))
  @Status(HttpStatus.OK)
  def tokenPojo(@Body form: ClientCredentialsForm): String = form.grant_type

  @Consumes(Array(MediaType.APPLICATION_FORM_URLENCODED))
  @Post(uri = "/methodparameter", produces = Array(MediaType.TEXT_PLAIN))
  @Status(HttpStatus.OK)
  def tokenMethodParam(
      grant_type: String,
      client_id: Optional[String],
      client_secret: Optional[String]
  ): String = grant_type

@Serdeable
case class ClientCredentialsForm(
    grant_type: String,
    client_id: Option[String] = None,
    client_secret: Option[String] = None
)
