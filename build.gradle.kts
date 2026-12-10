import org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jlleitschuh.gradle.ktlint.tasks.KtLintCheckTask

plugins {
    id("paavirkede-moduler")
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ktlint) apply false
}

// Kover løses på byggeclasspathen før pluginene i :libs:beregning kjøres.
project(":libs:beregning").buildscript.dependencies.constraints.add("classpath", libs.freemarker.get()) {
    because("GHSA-27j2-h3m2-8237 via Kover")
}

project(":libs:log") {
    plugins.withId("java-library") {
        // GHSA-6v53-7c9g-w56r: Fjern BOM-en når encoderen selv trekker inn jackson-core 3.1.7 eller nyere.
        dependencies.add("implementation", dependencies.platform(libs.jackson3.bom))
    }
}

subprojects {
    plugins.withId("org.jlleitschuh.gradle.ktlint") {
        // Fjern regelen når ktlint trekker inn Logback 1.5.34 eller nyere.
        dependencies.constraints.add("ktlint", libs.logback.classic.get()) {
            because("GHSA-jhq6-gfmj-v8fx og eldre Logback-sårbarheter i ktlint")
        }
        tasks.named("build") {
            dependsOn("ktlintFormat")
        }
        tasks.withType<KtLintCheckTask>().configureEach {
            dependsOn("ktlintFormat")
        }
    }

    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<KotlinJvmProjectExtension> {
            jvmToolchain(25)
        }

        tasks.withType<KotlinCompile> {
            compilerOptions.jvmTarget = JVM_25
        }

        dependencies {
            add("testImplementation", libs.kotest.assertions.core)
            add("testImplementation", libs.kotest.runner.junit5)
            constraints {
                add("testImplementation", libs.commons.compress.get()) {
                    because("GHSA-4g9r-vxhx-9pgx og GHSA-4265-ccf5-phj5 via Testcontainers")
                }
                // Fjern regelen når Kotest Testcontainers trekker inn LZ4 1.11.4 eller nyere.
                add("testImplementation", libs.lz4.java.get()) {
                    because("GHSA-xx22-p4ch-683r og øvrige LZ4-sårbarheter rettet i 1.11.4")
                }
                add("testImplementation", libs.snappy.java.get()) {
                    because("GHSA-gwq9-9ffj-mvrv og øvrige Snappy-sårbarheter rettet i 1.1.10.9")
                }
            }
        }
    }

    repositories {
        mavenCentral()
        maven { url = uri("https://packages.confluent.io/maven/") }

        val githubToken = System.getenv("GITHUB_TOKEN")
        if (githubToken.isNullOrEmpty()) {
            maven {
                name = "external-mirror-github-navikt"
                url = uri("https://github-package-registry-mirror.gc.nav.no/cached/maven-release")
            }
        } else {
            maven {
                name = "github-package-registry-navikt"
                url = uri("https://maven.pkg.github.com/navikt/maven-release")
                credentials {
                    username = "token"
                    password = githubToken
                }
            }
        }
    }

    tasks.withType<Test> {
        useJUnitPlatform()

        testLogging {
            showExceptions = true
            showStackTraces = true
            exceptionFormat = FULL
            events = setOf(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
        }
    }
}
