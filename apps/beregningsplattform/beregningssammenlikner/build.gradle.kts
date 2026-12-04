plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

group = "no.nav.utbetaling.beregning"

dependencies {
    implementation(project(":libs:beregningsflyt"))
    implementation(project(":libs:log"))
}
