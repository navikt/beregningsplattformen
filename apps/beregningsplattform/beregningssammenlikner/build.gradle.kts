plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

dependencies {
    implementation(project(":libs:beregningsflyt"))
    implementation(project(":libs:log"))
}
