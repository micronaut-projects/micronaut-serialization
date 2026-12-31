plugins {
    id("io.micronaut.build.internal.serde-scala-examples")
}

dependencies {
    implementation(projects.micronautSerdeJacksonCbor)
    implementation(mn.micronaut.http.server.netty)
    implementation(mn.micronaut.http.client)
}
