plugins {
    id("kotlin-conventions")
    kotlin("plugin.serialization")
    application
}

dependencies {
    implementation(project(":apps:beregningsplattform:oppdragsmottak"))
    implementation(project(":apps:beregningsplattform:beregningsmottak"))
    implementation(project(":apps:beregningsplattform:beregningssammenlikner"))
    implementation(project(":apps:beregningsplattform:skattekortmottak"))
    implementation(project(":libs:beregningcontext"))
    implementation(project(":libs:authentication"))
    implementation(project(":libs:token-client"))
    implementation(project(":libs:oppdrag"))
    implementation(project(":libs:log"))
    implementation(project(":libs:http"))
    implementation(project(":libs:jdbc"))
    implementation(project(":libs:kotlinx"))

    implementation(libs.jdbi.core)
    implementation(libs.jdbi.kotlin)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.metrics.micrometer)
    implementation(libs.micrometer.registry.prometheus)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotest.extensions.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.mockk)
    testImplementation(libs.mock.oauth2.server)

    constraints {
        testRuntimeOnly(libs.kafka.clients) {
            because(
                "GitHub Advisory Database: GHSA-ppj6-m59w-vr92 (>= 3.3.0, < 4.2.2), " +
                    "GHSA-7xcv-9qfj-9q57 (>= 2.4.0, < 4.2.2) og GHSA-j27v-m9ww-p89m (>= 4.1.0, < 4.2.2). " +
                    "Fjern regelen når Kotest Testcontainers trekker inn Kafka Clients 4.2.2 eller nyere.",
            )
        }
    }
}

application {
    mainClass.set("apps.beregningsplattform.ApplicationKt")
}
