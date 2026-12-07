plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    id("org.jlleitschuh.gradle.ktlint")
    id("publiser-bibliotek")
    `java-library`
}

dependencies {
    api(project(":libs:kotlinx"))
}
