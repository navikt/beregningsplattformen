plugins {
    id("kotlin-conventions")
    `java-library`
    `java-test-fixtures`
}

dependencies {
    api(libs.slf4j.api)
    implementation(libs.logback.classic)
    // GHSA-6v53-7c9g-w56r: Fjern BOM-en når encoderen selv trekker inn jackson-core 3.1.7 eller nyere.
    implementation(platform(libs.jackson3.bom))
    implementation(libs.logstash.logback.encoder)
}
