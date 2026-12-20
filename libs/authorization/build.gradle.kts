plugins {
    id("kotlin-conventions")
    `java-library`
}

dependencies {
    api(libs.ktor.server.auth.jwt)
}
