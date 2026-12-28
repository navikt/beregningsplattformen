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

    constraints {
        runtimeOnly("org.freemarker:freemarker:2.3.35") {
            because(
                "GitHub Advisory Database: GHSA-27j2-h3m2-8237 (>= 2.2.0, <= 2.3.34). " +
                    "Fjern regelen når Kover trekker inn FreeMarker 2.3.35 eller nyere.",
            )
        }
    }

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
