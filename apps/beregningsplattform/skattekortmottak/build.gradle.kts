plugins {
    id("kotlin-conventions")
    kotlin("plugin.serialization")
    `java-library`
}

dependencies {
    api(libs.ktor.server.core)
    api(libs.jdbi.core)

    // Libs
    api(project(":libs:domene"))
    implementation(project(":libs:beregningcontext"))

    // Bruker api fordi kode som oppretter Skattekort, må kunne sende inn en AzureTokenClient.
    api(project(":libs:token-client"))
    implementation(project(":libs:http"))
    implementation(project(":libs:kotlinx"))
    implementation(project(":libs:log"))

    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.serialization.kotlinx.json)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.server.content.negotiation)
    testImplementation(libs.ktor.server.netty)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.mockk)
    testImplementation(libs.kotest.extensions.now)
    testImplementation(libs.hikaricp)
    testImplementation(libs.flyway.core)
    testRuntimeOnly(libs.postgresql)
    testRuntimeOnly(libs.flyway.postgresql)
}
