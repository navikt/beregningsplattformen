plugins {
    id("kotlin-conventions")
    kotlin("plugin.serialization")
    `java-library`
}

dependencies {
    api(project(":libs:beregning"))
    api(project(":libs:oppdrag"))
    testImplementation(testFixtures(project(":libs:tid")))
}
