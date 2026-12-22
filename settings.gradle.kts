pluginManagement {
    includeBuild("build-logic")
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)

    repositories {
        mavenCentral()

        val githubToken = System.getenv("GITHUB_TOKEN")
        val navRepository = maven {
            if (githubToken.isNullOrEmpty()) {
                name = "external-mirror-github-navikt"
                url = uri("https://github-package-registry-mirror.gc.nav.no/cached/maven-release")
            } else {
                name = "github-package-registry-navikt"
                url = uri("https://maven.pkg.github.com/navikt/maven-release")
                credentials {
                    username = "token"
                    password = githubToken
                }
            }
        }

        exclusiveContent {
            forRepositories(navRepository)
            filter { includeGroup("no.nav.sokos.trekkrutine") }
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
    "libs:task",
    "libs:log",
    "libs:mq",
    "libs:oppdrag",
    "libs:beregning",
    "libs:beregningcontext",
    "libs:domene",
    "libs:beregningsflyt",
    "libs:tid",
)
