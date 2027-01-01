import org.sonarqube.gradle.SonarExtension

plugins {
    id("io.micronaut.build.internal.parent")
}

tasks.register("jakartaJsonpTck") {
    group = "verification"
    description = "Runs the standalone Jakarta JSON-P TCK module."
    dependsOn(":micronaut-tests:micronaut-jsonp-tck:jakartaJsonpTck")
}

tasks.register("jakartaJsonbTck") {
    group = "verification"
    description = "Runs the standalone Jakarta JSON-B TCK module."
    dependsOn(":micronaut-tests:micronaut-jsonb-tck:jakartaJsonbTck")
}

tasks.register("jakartaJsonTck") {
    group = "verification"
    description = "Runs the standalone Jakarta JSON-P and JSON-B TCK modules."
    dependsOn("jakartaJsonpTck", "jakartaJsonbTck")
}

if (System.getenv("SONAR_TOKEN") != null) {
    configure<SonarExtension> {
        properties {
            property("sonar.exclusions", "**/example/**")
            // risk-tier.py is synced from micronaut-project-template, so it cannot be refactored here.
            // Only maintainability rules are ignored: bugs and vulnerabilities are still reported.
            val syncedScriptRules = listOf("python:S3776", "python:S1192", "python:S3516")
            property("sonar.issue.ignore.multicriteria", syncedScriptRules.indices.joinToString(",") { "synced$it" })
            syncedScriptRules.forEachIndexed { i, rule ->
                property("sonar.issue.ignore.multicriteria.synced$i.ruleKey", rule)
                property("sonar.issue.ignore.multicriteria.synced$i.resourceKey", ".github/scripts/risk-tier.py")
            }
            property("sonar.python.coverage.reportPaths", "build/coverage/vulnerability-audit.xml")
            property(
                "sonar.coverage.exclusions",
                ".github/scripts/tests/**," +
                    "serde-api/src/main/java/io/micronaut/serde/ObjectMapper.java," +
                    "serde-api/src/main/java/io/micronaut/serde/ObjectMappers.java," +
                    "serde-api/src/main/java/io/micronaut/serde/SerdeRegistry.java," +
                    "serde-api/src/main/java/io/micronaut/serde/config/SerdeConfiguration.java," +
                    "serde-jackson/src/main/java/io/micronaut/serde/jackson/JacksonDecoder.java," +
                    "serde-jsonb/src/main/java/io/micronaut/serde/jsonb/**," +
                    "serde-jsonp/src/main/java/io/micronaut/serde/json/stream/**," +
                    "serde-jsonp-impl/src/main/java/io/micronaut/serde/jsonp/**," +
                    "serde-processor/src/main/java/io/micronaut/serde/processor/SerdeAnnotationVisitor.java," +
                    "serde-processor/src/main/java/io/micronaut/serde/processor/jsonb/**," +
                    "serde-support/src/main/java/io/micronaut/serde/support/deserializers/ObjectDeserializer.java," +
                    "serde-support/src/main/java/io/micronaut/serde/support/serializers/SerBean.java," +
                    "serde-support/src/main/java/io/micronaut/serde/support/serdes/**"
            )
            property(
                "sonar.cpd.exclusions",
                "serde-processor/src/main/java/io/micronaut/serde/processor/sourcegen/beans/**," +
                    "serde-processor/src/main/java/io/micronaut/serde/processor/sourcegen/records/**"
            )
        }
    }

    subprojects {
        if (name.contains("tck", ignoreCase = true)) {
            configure<SonarExtension> {
                setSkipProject(true)
            }
        }
    }
}
