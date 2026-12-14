plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
}

dependencies {
    api(project(":libs:domene"))
    api(project(":libs:tid"))

    implementation(libs.jackson3.module.kotlin)
    implementation(libs.jackson3.dataformat.xml)
    implementation(libs.jackson3.module.jakarta.xmlbind.annotations)

    testImplementation(testFixtures(project(":libs:tid")))
}
