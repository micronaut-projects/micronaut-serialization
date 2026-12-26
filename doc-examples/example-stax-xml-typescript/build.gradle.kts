plugins {
    id("io.micronaut.build.internal.serde-typescript-examples")
}

dependencies {
    implementation(projects.micronautSerdeStaxXml)
    implementation(mn.jackson.dataformat.xml)
}
