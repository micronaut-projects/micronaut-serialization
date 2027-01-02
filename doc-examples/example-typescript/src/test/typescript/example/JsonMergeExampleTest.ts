import { Argument } from "java:io.micronaut.core.type";
import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { DeploymentWindow, ReleaseConfiguration } from "./ReleaseConfiguration";

@MicronautTest
export class JsonMergeExampleTest {

    @Test
    testMergeNestedReleaseConfiguration(objectMapper: ObjectMapper): void {
        const window = new DeploymentWindow();
        window.day = "Friday";
        window.timeZone = "UTC";
        const release = new ReleaseConfiguration();
        release.service = "checkout";
        release.owner = "platform";
        release.deploymentWindow = window;

        const updated = objectMapper.updateValue(release, Argument.of(ReleaseConfiguration), json(`
            {
              "owner": "growth",
              "deploymentWindow": {
                "day": "Tuesday"
              }
            }
            `));

        Assertions.assertEquals("checkout", updated.service);
        Assertions.assertEquals("growth", updated.owner);
        Assertions.assertEquals("Tuesday", updated.deploymentWindow.day);
        Assertions.assertEquals("UTC", updated.deploymentWindow.timeZone);
    }

    @Test
    testMergeReleaseLabels(objectMapper: ObjectMapper): void {
        const release = new ReleaseConfiguration();
        release.labels = new Map([["environment", "production"], ["region", "us-east"]]);

        const updated = objectMapper.updateValue(release, Argument.of(ReleaseConfiguration), json(`
            {
              "labels": {
                "version": "2026.06",
                "region": "eu-west"
              }
            }
            `));

        Assertions.assertEquals("production", updated.labels.get("environment"));
        Assertions.assertEquals("eu-west", updated.labels.get("region"));
        Assertions.assertEquals("2026.06", updated.labels.get("version"));
    }
}

function json(text: string): Uint8Array {
    return new TextEncoder().encode(text);
}
