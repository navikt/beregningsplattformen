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

    api(project(":libs:oppdrag"))
    api(project(":libs:database"))
    testImplementation(libs.micrometer.registry.prometheus)
    testImplementation(libs.testcontainers.postgresql)
}
