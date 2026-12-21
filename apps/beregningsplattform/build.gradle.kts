plugins {
    id("kotlin-conventions")
    kotlin("plugin.serialization")
    application
}

dependencies {
    implementation(project(":apps:beregningsplattform:oppdragsmottak"))
    implementation(project(":apps:beregningsplattform:beregningsmottak"))
    implementation(project(":apps:beregningsplattform:beregningssammenlikner"))
    implementation(project(":apps:beregningsplattform:skattekortmottak"))

    // Libs
    implementation(project(":libs:beregningcontext"))
    implementation(project(":libs:authentication"))
    implementation(project(":libs:token-client"))
    implementation(project(":libs:oppdrag"))
    implementation(project(":libs:log"))
    implementation(project(":libs:http"))
    implementation(project(":libs:jdbc"))
    implementation(libs.jdbi.core)
    implementation(libs.jdbi.kotlin)
    implementation(project(":libs:kotlinx"))
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.metrics.micrometer)
    implementation(libs.micrometer.registry.prometheus)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotest.extensions.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.mockk)
    testImplementation(libs.mock.oauth2.server)
}

application {
    mainClass.set("apps.beregningsplattform.ApplicationKt")
}
