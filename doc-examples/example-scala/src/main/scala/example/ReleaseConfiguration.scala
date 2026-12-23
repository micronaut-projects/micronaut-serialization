package example

import com.fasterxml.jackson.annotation.JsonMerge
import io.micronaut.serde.annotation.Serdeable

import java.util

@Serdeable
class ReleaseConfiguration:
  var service: String = ""
  var owner: String = ""
  @JsonMerge
  var deploymentWindow: ReleaseConfiguration.DeploymentWindow = ReleaseConfiguration.DeploymentWindow()
  @JsonMerge
  var labels: util.Map[String, String] = util.LinkedHashMap()

object ReleaseConfiguration:
  @Serdeable
  class DeploymentWindow:
    var day: String = ""
    var timeZone: String = ""
