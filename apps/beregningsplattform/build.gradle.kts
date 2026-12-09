plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    id("org.jlleitschuh.gradle.ktlint")
    application
}

group = "no.nav.utbetaling.beregning"

dependencies {
    implementation(project(":apps:beregningsplattform:oppdragsmottak"))
    implementation(project(":apps:beregningsplattform:beregningsmottak"))
    implementation(project(":apps:beregningsplattform:beregningssammenlikner"))
    implementation(project(":apps:beregningsplattform:skattekort"))

    // Libs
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
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.metrics.micrometer)
    implementation(libs.micrometer.registry.prometheus)

    testImplementation(libs.kotliquery)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotest.extensions.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.mockk)
    testImplementation(libs.mock.oauth2.server)
}

application {
    mainClass.set("no.nav.utbetaling.beregning.beregningsplattform.ApplicationKt")
}
