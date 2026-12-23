plugins {
    id("kotlin-conventions")
    `java-library`
}

dependencies {
    implementation(project(":libs:beregningsflyt"))
    implementation(project(":libs:log"))

    testImplementation(testFixtures(project(":libs:log")))
}
