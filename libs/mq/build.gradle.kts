plugins {
    id("kotlin-conventions")
    `java-library`
    `java-test-fixtures`
}

dependencies {
    api(libs.slf4j.api)
    api(libs.ibm.mq.client)
    api(libs.opentelemetry.api)
    api(libs.opentelemetry.context)
}
