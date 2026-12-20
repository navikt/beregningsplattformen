plugins {
    id("kotlin-conventions")
    alias(libs.plugins.kotlin.serialization)
    `java-library`
}

dependencies {
    api(project(":libs:beregning"))
    api(project(":libs:oppdrag"))
    testImplementation(testFixtures(project(":libs:tid")))
}
