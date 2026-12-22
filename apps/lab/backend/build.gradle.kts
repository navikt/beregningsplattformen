plugins {
    id("kotlin-conventions")
    kotlin("plugin.serialization")
    application
}

dependencies {
    implementation(project(":libs:authentication"))
    implementation(project(":libs:domene"))
    implementation(project(":libs:beregningsflyt"))
    implementation(project(":libs:http"))
    implementation(project(":libs:kotlinx"))
    implementation(project(":libs:log"))

    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.request.validation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.metrics.micrometer)

    // Micrometer
    implementation(libs.micrometer.registry.prometheus)

    testImplementation(testFixtures(project(":libs:log")))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.mock.oauth2.server)
    testImplementation(libs.mockk)
}

application {
    mainClass.set("apps.lab.backend.LabKt")
}
