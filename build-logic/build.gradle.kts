plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
}

tasks.test {
    useJUnitPlatform()
}

gradlePlugin {
    plugins {
        register("publiserBibliotek") {
            id = "publiser-bibliotek"
            implementationClass = "PubliserBibliotekPlugin"
        }
        register("påvirkedeModuler") {
            id = "paavirkede-moduler"
            implementationClass = "PåvirkedeModulerPlugin"
        }
    }
}
