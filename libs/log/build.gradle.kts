plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
    `java-test-fixtures`
}

dependencies {
    api(libs.logback.classic)
    implementation(libs.logstash.logback.encoder)
}
