plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

dependencies {
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.ktlint.gradle.plugin)
    implementation(libs.kover.gradle.plugin)

    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
}

tasks.test {
    useJUnitPlatform()
}

gradlePlugin {
    plugins {
        register("påvirkedeModuler") {
            id = "paavirkede-moduler"
            implementationClass = "ci.PåvirkedeModulerPlugin"
        }
    }
}
