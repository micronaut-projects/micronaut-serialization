import { JsonMerge } from "java:com.fasterxml.jackson.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
export class DeploymentWindow {
    day: string = "";
    timeZone: string = "";
}

@Serdeable
export class ReleaseConfiguration {
    service: string = "";
    owner: string = "";
    @JsonMerge
    deploymentWindow: DeploymentWindow = new DeploymentWindow();
    @JsonMerge
    labels: Map<string, string> = new Map();
}
