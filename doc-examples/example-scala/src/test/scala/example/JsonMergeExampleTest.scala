package example

import io.micronaut.core.`type`.Argument
import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertSame}
import org.junit.jupiter.api.Test

import java.nio.charset.StandardCharsets.UTF_8
import java.util

@MicronautTest
class JsonMergeExampleTest(objectMapper: ObjectMapper):

  @Test
  def testMergeNestedReleaseConfiguration(): Unit =
    val window = ReleaseConfiguration.DeploymentWindow()
    window.day = "Friday"
    window.timeZone = "UTC"

    val release = ReleaseConfiguration()
    release.service = "checkout"
    release.owner = "platform"
    release.deploymentWindow = window

    objectMapper.updateValue(
      release,
      Argument.of(classOf[ReleaseConfiguration]),
      """
      {
        "owner": "growth",
        "deploymentWindow": {
          "day": "Tuesday"
        }
      }
      """.getBytes(UTF_8)
    )

    assertEquals("growth", release.owner)
    assertSame(window, release.deploymentWindow)
    assertEquals("Tuesday", release.deploymentWindow.day)
    assertEquals("UTC", release.deploymentWindow.timeZone)

  @Test
  def testMergeReleaseLabels(): Unit =
    val release = ReleaseConfiguration()
    release.labels = util.LinkedHashMap(util.Map.of(
      "environment", "production",
      "region", "us-east"
    ))

    objectMapper.updateValue(
      release,
      Argument.of(classOf[ReleaseConfiguration]),
      """
      {
        "labels": {
          "version": "2026.06",
          "region": "eu-west"
        }
      }
      """.getBytes(UTF_8)
    )

    assertEquals("production", release.labels.get("environment"))
    assertEquals("eu-west", release.labels.get("region"))
    assertEquals("2026.06", release.labels.get("version"))
