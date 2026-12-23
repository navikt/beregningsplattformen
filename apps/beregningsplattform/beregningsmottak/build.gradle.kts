plugins {
    id("kotlin-conventions")
    kotlin("plugin.serialization")
    `java-library`
}

dependencies {
    api(libs.micrometer.registry.prometheus)
    api(project(":libs:mq"))
    api(project(":libs:domene"))

    implementation(project(":libs:kotlinx"))
    implementation(project(":libs:log"))
    implementation(libs.jdbi.core)
    implementation(libs.jdbi.kotlin)

    testImplementation(project(":libs:jdbc"))
    testImplementation(testFixtures(project(":libs:log")))
    testImplementation(libs.testcontainers.postgresql)
}
