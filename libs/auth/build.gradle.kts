plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    `java-library`
    id("org.jlleitschuh.gradle.ktlint")
}

dependencies {
    api(libs.ktor.client.core)
    api(libs.slf4j.api)
    api(libs.ktor.server.auth.jwt)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.ktor.client.cio)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.serialization.kotlinx.json)
    testImplementation(libs.nimbus.jose.jwt)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.server.netty)
    testImplementation(libs.ktor.server.content.negotiation)
}
