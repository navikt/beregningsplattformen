plugins {
    id("kotlin-conventions")
    kotlin("plugin.serialization")
    `java-library`
}

dependencies {
    api(project(":libs:kotlinx"))
}
