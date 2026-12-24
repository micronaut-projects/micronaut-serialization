plugins {
    id("io.micronaut.build.internal.serde-typescript-examples")
}

dependencies {
    implementation(projects.micronautSerdeJsonb)
    implementation(libs.managed.jakarta.json.bindApi)
}
