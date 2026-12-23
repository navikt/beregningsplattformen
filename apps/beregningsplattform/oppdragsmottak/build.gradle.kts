plugins {
    id("kotlin-conventions")
    `java-library`
}

dependencies {
    api(libs.jdbi.core)
    api(project(":libs:domene"))
    api(project(":libs:oppdrag"))

    implementation(libs.micrometer.core)
    implementation(project(":libs:mq"))
    implementation(project(":libs:log"))
    implementation(project(":libs:beregningcontext"))

    testImplementation(testFixtures(project(":libs:mq")))
    testImplementation(project(":libs:jdbc"))
    testImplementation(testFixtures(project(":libs:log")))
    testImplementation(libs.micrometer.registry.prometheus)
    testImplementation(libs.testcontainers.postgresql)
}
