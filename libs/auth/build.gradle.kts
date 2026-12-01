plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    `java-library`
    id("org.jlleitschuh.gradle.ktlint")
}

dependencies {
    api(project(":libs:jwt"))
    api(project(":libs:http"))
    implementation(project(":libs:log"))
    api(libs.ktor.server.auth.jwt)

    testImplementation(testFixtures(project(":libs:jwt")))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.server.netty)
    testImplementation(libs.ktor.server.content.negotiation)
}
