plugins {
    id("kotlin-conventions")
    alias(libs.plugins.kotlin.serialization)
    `java-library`
}

dependencies {
    api(project(":libs:kotlinx"))
}
