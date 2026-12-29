plugins {
    id("io.micronaut.build.internal.serde-typescript-examples")
}

dependencies {
    implementation(projects.micronautSerdeApacheCommonsCsv)
    implementation(projects.micronautSerdeJackson)
}
