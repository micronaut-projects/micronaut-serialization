plugins {
    id ("java")
    id ("io.micronaut.build.internal.serde-base")
    id ("org.graalvm.buildtools.native")
}

dependencies {

    testImplementation(mn.micronaut.http.server.tck)
    testImplementation(projects.micronautSerdeJackson)
    testRuntimeOnly(mnLogging.logback.classic)

    testAnnotationProcessor(platform(mn.micronaut.core.bom))
    testAnnotationProcessor(mn.micronaut.inject.java)
    testAnnotationProcessor(projects.micronautSerdeProcessor)
    testAnnotationProcessor(mnValidation.micronaut.validation.processor)

    testImplementation(mn.micronaut.http.server.netty)
    testImplementation(mn.micronaut.http.client)
    testImplementation(libs.junit.platform.engine)
    testImplementation(mnTest.junit.jupiter.engine)
    testImplementation(mnValidation.micronaut.validation)
}

tasks.withType<Test> {
    useJUnitPlatform()
    // registers TckExclusions, which disables single methods of the TCK
    systemProperty("junit.jupiter.extensions.autodetection.enabled", "true")
}

graalvmNative {
    binaries {
        all {
            // as core's own native TCK: large bodies are read with a shared arena. The static resources
            // of the TCK jar are included by src/test/resources/META-INF/native-image/resource-config.json
            buildArgs.add("-H:+SharedArenaSupport")
        }
    }
}
