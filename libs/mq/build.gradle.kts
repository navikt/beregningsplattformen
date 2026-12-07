plugins {
    kotlin("jvm")
    id("org.jlleitschuh.gradle.ktlint")
    `java-library`
    `java-test-fixtures`
}

dependencies {
    api(project(":libs:log"))
    api("com.ibm.mq:com.ibm.mq.jakarta.client:10.0.1.0")
    api("io.opentelemetry:opentelemetry-api:1.68.0")
    api("io.opentelemetry:opentelemetry-context:1.68.0")
}
