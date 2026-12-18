import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    `java-library`
    `java-test-fixtures`
    id("kotlin-conventions")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":libs:domene"))
    api(project(":libs:tid"))
    api(libs.kotlinx.serialization.json)
    implementation(libs.trekkrutine2025)
    api(libs.trekkrutine2026)
    implementation(libs.bundles.jackson)
    implementation(libs.kotlin.logging)
    implementation(libs.kotlin.reflect)

    testFixturesApi(libs.kotest.assertions.core)
    testFixturesImplementation(libs.bundles.jackson)
    testImplementation(testFixtures(project(":libs:tid")))
    testRuntimeOnly(libs.logback.classic)
}

tasks.withType<KotlinCompile>().configureEach {
    dependsOn("ktlintFormat")
}

tasks.withType<Test>().configureEach {
    // The integration runner needs filesystem directories, not resource URLs from the main JAR.
    classpath = files(
        sourceSets.main
            .get()
            .output.resourcesDir,
    ) + classpath
    listOf("kotest.filter.tests", "kotest.tags", "kotest.tags.include", "kotest.tags.exclude").forEach { key ->
        System.getProperty(key)?.takeIf { it.isNotBlank() }?.let { value ->
            systemProperty(key, value)
        }
    }
    testLogging {
        showStandardStreams = true
    }
    val profileMode =
        providers
            .gradleProperty("profileMode")
            .orNull
            ?.trim()
            ?.lowercase()
    when (profileMode) {
        null, "", "default" -> Unit
        "no-tiered" -> jvmArgs("-XX:-TieredCompilation")
        "no-inline" -> jvmArgs("-XX:MaxInlineLevel=0")
        "xint" -> jvmArgs("-Xint")
        else -> throw IllegalArgumentException("Unknown -PprofileMode=$profileMode. Expected default, no-tiered, no-inline, xint")
    }
    if (providers.gradleProperty("testJfr").orNull?.toBooleanStrictOrNull() == true) {
        jvmArgs(
            "-XX:FlightRecorderOptions=stackdepth=256",
            "-XX:StartFlightRecording=filename=build/reports/test.jfr,dumponexit=true,settings=profile,jdk.ExecutionSample#period=2ms,jdk.NativeMethodSample#period=2ms",
        )
    }
}
