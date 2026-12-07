plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    id("publiser-bibliotek")
    `java-library`
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
}
