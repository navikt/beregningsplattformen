plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

group = "no.nav.utbetaling.beregning"

dependencies {
    implementation(libs.micrometer.core)
    implementation(libs.kotlinx.coroutines.core)
    implementation(project(":libs:mq"))
    implementation(project(":libs:log"))
    api(project(":libs:jdbc"))

    api(project(":libs:oppdrag"))
    testImplementation(testFixtures(project(":libs:mq")))
    testImplementation(libs.hikaricp)
    testImplementation(libs.flyway.core)
    testRuntimeOnly(libs.postgresql)
    testRuntimeOnly(libs.flyway.postgresql)
    testImplementation(libs.micrometer.registry.prometheus)
    testImplementation(libs.testcontainers.postgresql)
}
