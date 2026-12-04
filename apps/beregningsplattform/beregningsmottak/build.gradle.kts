plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

group = "no.nav.utbetaling.beregning"

dependencies {
    api(libs.micrometer.registry.prometheus)
    implementation(project(":libs:kotlinx"))
    api(project(":libs:mq"))
    api(project(":libs:oppdrag"))
    api(project(":libs:domene"))
    implementation(project(":libs:log"))
}
