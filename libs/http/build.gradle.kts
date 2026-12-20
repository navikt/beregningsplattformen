plugins {
    id("kotlin-conventions")
    `java-library`
}

dependencies {
    api(libs.slf4j.api)
    api(libs.ktor.client.core)
    api(libs.kotlinx.serialization.json)
    api(libs.ktor.client.logging)

    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.serialization.kotlinx.json)
}
