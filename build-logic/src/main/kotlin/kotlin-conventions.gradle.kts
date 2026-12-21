import ci.artefaktnavn
import kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension
import org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jlleitschuh.gradle.ktlint.tasks.KtLintCheckTask

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jlleitschuh.gradle.ktlint")
}

val berOmRapport = gradle.startParameter.taskNames.any {
    it.substringAfterLast(':') in setOf("koverXmlReport", "koverHtmlReport")
}
if (providers.gradleProperty("kover").isPresent || berOmRapport) {
    pluginManager.apply("org.jetbrains.kotlinx.kover")
    val rapportfil = layout.buildDirectory.file("reports/kover/${project.path.artefaktnavn()}.xml")
    extensions.configure<KoverProjectExtension> {
        reports {
            total {
                xml { xmlFile.set(rapportfil) }
            }
        }
    }
}

kotlin {
    jvmToolchain(25)
}

val katalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    fun bibliotek(alias: String) = katalog.findLibrary(alias).orElseThrow {
        GradleException("Fant ikke «$alias» i gradle/libs.versions.toml")
    }

    testImplementation(bibliotek("kotest-assertions-core"))
    testImplementation(bibliotek("kotest-runner-junit5"))

    constraints {
        // Fjern regelen når ktlint trekker inn Logback 1.5.34 eller nyere.
        add("ktlint", bibliotek("logback-classic")) {
            because("GHSA-jhq6-gfmj-v8fx og eldre Logback-sårbarheter i ktlint")
        }

        add("testImplementation", bibliotek("commons-compress")) {
            because("GHSA-4g9r-vxhx-9pgx og GHSA-4265-ccf5-phj5 via Testcontainers")
        }

        // Fjern regelen når Kotest Testcontainers trekker inn LZ4 1.11.4 eller nyere.
        add("testImplementation", bibliotek("lz4-java")) {
            because("GHSA-xx22-p4ch-683r og øvrige LZ4-sårbarheter rettet i 1.11.4")
        }

        add("testImplementation", bibliotek("snappy-java")) {
            because("GHSA-gwq9-9ffj-mvrv og øvrige Snappy-sårbarheter rettet i 1.1.10.9")
        }
    }
}

tasks.named("build") {
    dependsOn("ktlintFormat")
}

tasks.withType<KtLintCheckTask>().configureEach {
    dependsOn("ktlintFormat")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()

    testLogging {
        showExceptions = true
        showStackTraces = true
        exceptionFormat = FULL
        events = setOf(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
    }
}
