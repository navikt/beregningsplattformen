pluginManagement {
    includeBuild("build-logic")
}

rootProject.name = "beregningsplattformen"

include(
    "apps:beregningsplattform",
    "apps:beregningsplattform:oppdragsmottak",
    "apps:beregningsplattform:beregningsmottak",
    "apps:beregningsplattform:beregningssammenlikner",
    "apps:beregningsplattform:skattekort",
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
    "libs:jobb",
    "libs:log",
    "libs:mq",
    "libs:oppdrag",
    "libs:beregning",
    "libs:domene",
    "libs:beregningsflyt",
    "libs:tid",
)
