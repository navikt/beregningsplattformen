---
name: gradle-oppsett
description: Følg Gradle-oppsettet i navikt/beregningsplattformen. Bruk ved gjennomgang eller endring av build.gradle.kts, settings.gradle.kts, build-logic, versjonskatalogen, Gradle Wrapper eller ved nye Gradle-moduler. Bruk gradle-sarbarheter for Dependabot-varsler og vurdering av sikkerhetsconstraints.
---

# Gradle-oppsett i beregningsplattformen

## Finn riktig sted for endringen

| Fil eller katalog | Ansvar |
|---|---|
| [`settings.gradle.kts`](../../../settings.gradle.kts) | Registrerer modulene under `apps/` og `libs/`, inkluderer `build-logic` og konfigurerer repositories for hovedbygget. |
| [`build.gradle.kts`](../../../build.gradle.kts) | Bruker `paavirkede-moduler` og gjør Kotlin Serialization-pluginen tilgjengelig med `apply false`. Hold rotfila liten. |
| [`gradle/libs.versions.toml`](../../../gradle/libs.versions.toml) | Versjoner og aliaser for eksterne avhengigheter og plugins. Hovedbygget og `build-logic` bruker samme katalog. |
| [`build-logic/`](../../../build-logic/) | Inkludert bygg med egne Gradle-filer og repositories. Her ligger convention-pluginen, CI-oppgavene og testene deres. |
| `apps/**/build.gradle.kts` og `libs/**/build.gradle.kts` | Modulspesifikke plugins, avhengigheter og oppgaver. Lab-frontenden bruker pnpm og inngår ikke i Gradle-bygget. |

## Følg konvensjonene

- Bruk `id("kotlin-conventions")` i Kotlin-modulene. [Convention-pluginen](../../../build-logic/src/main/kotlin/kotlin-conventions.gradle.kts) setter JVM-toolchain, JUnit Platform, felles Kotest-avhengigheter, ktlint og delte sikkerhetsconstraints. Ikke gjenta oppsettet i modulen eller innfør `allprojects {}` eller `subprojects {}` for å dele konfigurasjon.
- Bruk `java-library` i bibliotekmoduler. Bruk `api` når konsumentene trenger avhengigheten som del av bibliotekets offentlige API. Bruk ellers `implementation`. Sett pakkenavn til `libs.<modulnavn>` uten bindestrek, som `libs.tokenclient`.
- Bruk `libs.*` for eksterne avhengigheter og `project(":libs:...")` for interne. Bruk `alias(libs.plugins.kotlin.serialization)` der modulen trenger Kotlin Serialization. I den prekompilerte convention-pluginen oppgis plugin-ID-ene direkte, mens plugin-avhengighetene deklareres i `build-logic/build.gradle.kts`.
- Registrer nye moduler i `settings.gradle.kts`. Bruk `tasks.register`, `tasks.named` og `configureEach` der det passer, slik at Gradle ikke konfigurerer oppgaver unødvendig.
- Legg modulspesifikke regler i modulens byggfil. For eksempel ligger Jackson-BOM-en i `libs/log/build.gradle.kts`. For sikkerhetsregler og avhengighetsvalg, følg [gradle-sarbarheter](../gradle-sarbarheter/SKILL.md).
- La `ktlintFormat` kjøre automatisk ved lokale bygg og lintkjøringer. Bruk `-x ktlintFormat` når du verifiserer som i CI uten å omskrive kildefiler.
- `koverHtmlReport` og `koverXmlReport` aktiverer Kover automatisk. Når CI kjører testene i et eget steg, bruk `-Pkover` i teststeget og `koverXmlReport -x test` for å lage [rapporten](../../workflows/README.md#testdekning) uten å kjøre testene på nytt.
- Bruk `./gradlew`, ikke en global Gradle-installasjon. Hent gjeldende Gradle-versjon fra `gradle/wrapper/gradle-wrapper.properties` og JDK-versjon fra convention-pluginen. Ved en tilsiktet endring av Wrapper-distribusjonen skal `distributionSha256Sum` stemme med Gradles offisielle sjekksum.

## Verifiser endringer

Ikke kjør Gradle-bygg, tester eller deploy for endringer som bare gjelder Markdown eller `dokumentasjon/`. Kontroller dokumentasjonen og lenkene. Ved blandede endringer velger du tester ut fra filene som kan påvirke bygget eller appen.

Kjør fra repoets rot. Velg bygg for berørte moduler ved avgrensede endringer. Kjør hele hovedbygget når en delt konvensjon eller en global Gradle-fil endres.

```sh
./gradlew :libs:oppdrag:build -x ktlintFormat
./gradlew build -x ktlintFormat
./gradlew :build-logic:test
```

`build` dekker bygg, tester og ktlint i de valgte Kotlin-modulene. Kjør `:build-logic:test` separat ved endringer i `build-logic`. Databasetester som bruker Testcontainers, trenger en Docker-runtime.

Hovedbygget bruker Configuration Cache og Build Cache. Ikke slå av disse i repoet for å få en endring til å passere. Hvis en sjekk ikke kan kjøres, oppgi hvilken kommando som gjenstår og hvorfor.

Ved endringer i modulvalg eller deployvalg, oppdater testene i `build-logic` og sjekk resultatene mot [workflow-dokumentasjonen](../../workflows/README.md). `paavirkedeModuler` bruker Git-diff mellom commits og følger prosjektavhengigheter. Oppgaven ser ikke endringer som ikke er committet. Ta med modulene de berører når du velger hva du skal teste.

Se også [Gradles dokumentasjon](https://docs.gradle.org/current/userguide/userguide.html).
