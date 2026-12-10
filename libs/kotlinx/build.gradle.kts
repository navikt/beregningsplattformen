plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    id("publiser-bibliotek")
    `java-library`
}

dependencies {
    api(libs.kotlinx.serialization.json)
}
