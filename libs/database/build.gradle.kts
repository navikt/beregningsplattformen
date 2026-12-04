plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
}

dependencies {
    api(libs.hikaricp)
    api(libs.flyway.core)
    api(libs.jdbi.core)
    implementation(libs.jdbi.kotlin)
    implementation(libs.slf4j.api)

    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.flyway.postgresql)

    testImplementation(libs.testcontainers.postgresql)
}
