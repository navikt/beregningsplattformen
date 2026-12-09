plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

dependencies {
    api(libs.logback.classic)
    implementation(libs.logstash.logback.encoder)
}
