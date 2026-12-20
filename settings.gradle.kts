pluginManagement {
    includeBuild("build-logic")
}

dependencyResolutionManagement {
    @Suppress("UnstableApiUsage")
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
}

rootProject.name = "beregningsplattformen"

include(
    "apps:beregningsplattform",
    "apps:beregningsplattform:oppdragsmottak",
    "apps:beregningsplattform:beregningsmottak",
    "apps:beregningsplattform:beregningssammenlikner",
    "apps:beregningsplattform:skattekortmottak",
    "apps:trekk",
    "apps:lab:backend",
)

include(
    "libs:authentication",
    "libs:authorization",
    "libs:token-client",
    "libs:http",
    "libs:jdbc",
    "libs:kotlinx",
    "libs:log",
    "libs:mq",
    "libs:oppdrag",
    "libs:beregning",
    "libs:domene",
    "libs:beregningsflyt",
    "libs:tid",
)