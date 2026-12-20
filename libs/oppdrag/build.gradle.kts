plugins {
    id("kotlin-conventions")
    `java-library`
}

dependencies {
    api(project(":libs:domene"))
    api(project(":libs:tid"))

    implementation(libs.jackson3.module.kotlin)
    implementation(libs.jackson3.dataformat.xml)
    implementation(libs.jackson3.module.jakarta.xmlbind.annotations)

    testImplementation(testFixtures(project(":libs:tid")))
}
