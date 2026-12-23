plugins {
    id("io.micronaut.build.internal.serde-scala-examples")
}

dependencies {
    implementation(projects.micronautSerdeStaxXml)
    compileOnly(mn.jackson.dataformat.xml)
    compileOnly(libs.managed.jakarta.xml.bindApi)
}
