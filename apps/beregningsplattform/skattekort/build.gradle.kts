plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

group = "no.nav.utbetaling.beregning"

dependencies {
    api(libs.ktor.server.core)
    implementation(libs.kotliquery)

    // Libs
    implementation(project(":libs:domene"))
    implementation(project(":libs:auth"))
    implementation(project(":libs:http"))
    implementation(project(":libs:jdbc"))
    implementation(project(":libs:kotlinx"))
    implementation(project(":libs:log"))

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.server.netty)
    testImplementation(libs.testcontainers.postgresql)
}
