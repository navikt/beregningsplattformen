plugins {
    id("kotlin-conventions")
    `java-library`
}

dependencies {
    implementation(libs.micrometer.core)
    implementation(project(":libs:mq"))
    implementation(project(":libs:log"))
    implementation(project(":libs:beregningcontext"))
    api(libs.jdbi.core)

    api(project(":libs:domene"))
    api(project(":libs:oppdrag"))
    testImplementation(testFixtures(project(":libs:mq")))
    testImplementation(libs.hikaricp)
    testImplementation(libs.flyway.core)
    testRuntimeOnly(libs.postgresql)
    testRuntimeOnly(libs.flyway.postgresql)
    testImplementation(libs.micrometer.registry.prometheus)
    testImplementation(libs.testcontainers.postgresql)
}
