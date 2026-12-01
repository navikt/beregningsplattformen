plugins {
    kotlin("jvm")
    `java-library`
    `java-test-fixtures`
    id("org.jlleitschuh.gradle.ktlint")
}

dependencies {
    implementation(libs.kotlinx.serialization.json)

    testFixturesApi(libs.nimbus.jose.jwt)
}
