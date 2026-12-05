plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    `java-library`
    id("org.jlleitschuh.gradle.ktlint")
}

dependencies {
    api(libs.ktor.client.core)
    api(libs.slf4j.api)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.ktor.client.cio)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.serialization.kotlinx.json)
    testImplementation(libs.ktor.server.netty)
}
