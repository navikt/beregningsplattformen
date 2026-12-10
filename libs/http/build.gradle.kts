plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

dependencies {
    api(libs.slf4j.api)
    api(libs.ktor.client.content.negotiation)
    api(libs.ktor.client.cio)
    api(libs.ktor.serialization.kotlinx.json)
    api(libs.kotlinx.serialization.json)
    api(libs.ktor.client.logging)
}
