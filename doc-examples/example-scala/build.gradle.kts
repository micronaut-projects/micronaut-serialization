plugins {
    id("io.micronaut.build.internal.serde-scala-examples")
}

dependencies {
    implementation(projects.micronautSerdeJackson)
    implementation(projects.micronautSerdeYaml)
    implementation(projects.micronautSerdeProperties)
    implementation(mn.micronaut.http.server.netty)
    implementation(mn.micronaut.http.client)
}
