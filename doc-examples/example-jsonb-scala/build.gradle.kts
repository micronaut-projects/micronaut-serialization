plugins {
    id("io.micronaut.build.internal.serde-scala-examples")
}

dependencies {
    implementation(projects.micronautSerdeJsonb)
    implementation(libs.managed.jakarta.json.bindApi)
}
