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

subprojects {
    plugins.withId("org.jlleitschuh.gradle.ktlint") {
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
