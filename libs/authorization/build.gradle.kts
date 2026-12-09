plugins {
    kotlin("jvm")
    `java-library`
    id("org.jlleitschuh.gradle.ktlint")
}

dependencies {
    api(libs.ktor.server.auth.jwt)
}
