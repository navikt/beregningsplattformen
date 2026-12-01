plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

group = "no.nav.utbetaling.beregning"

dependencies {
    implementation(libs.micrometer.core)
    implementation(project(":libs:mq"))
    implementation(project(":libs:log"))
    implementation(libs.jdbi.core)
    implementation(libs.jdbi.kotlin)

    api(project(":libs:oppdrag"))
    implementation(project(":libs:jdbc"))
    testImplementation(libs.micrometer.registry.prometheus)
    testImplementation(libs.testcontainers.postgresql)
}
