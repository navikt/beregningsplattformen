plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    id("org.jlleitschuh.gradle.ktlint")
    application
}

group = "no.nav.utbetaling.beregning"

dependencies {
    // Libs
    implementation(project(":libs:authentication"))
    implementation(project(":libs:authorization"))
    implementation(project(":libs:tid"))
    implementation(project(":libs:log"))
    implementation(project(":libs:http"))
    implementation(project(":libs:kotlinx"))
    implementation(project(":libs:mq"))
    implementation(project(":libs:jdbc"))

    // Ktor
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.auth.jwt)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.request.validation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.metrics.micrometer)

    // Database
    implementation(libs.postgresql)
    implementation(libs.jdbi.core)
    implementation(libs.jdbi.kotlin)

    // Micrometer
    implementation(libs.micrometer.registry.prometheus)

    // Tests
    testImplementation(testFixtures(project(":libs:mq")))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.mockk)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.mock.oauth2.server)
}

application {
    mainClass.set("no.nav.utbetaling.beregning.trekk.ApplicationKt")
}
