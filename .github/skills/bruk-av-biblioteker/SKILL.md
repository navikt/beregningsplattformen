---
name: bruk-av-biblioteker
description: Velg og bruk interne Kotlin-biblioteker under libs/ i beregningsplattformen. Bruk når kode trenger domenetyper, beregningsflyt, tidslinjer eller felles tekniske hjelpere. Bruk også ved endringer i libs/ som kan påvirke oppførselen eller det offentlige API-et, selv om API-signaturen er uendret.
---

# Bruk av interne biblioteker

## Velg bibliotek etter oppgaven

Sjekk først bibliotekets offentlige API, tester og en eksisterende konsument. Bruk tabellen som inngang, ikke som erstatning for å lese koden.

| Oppgave | Bibliotek og inngang |
|---|---|
| Kjøre hele beregningsflyten fra et beregningsgrunnlag | [`beregningsflyt`](../../../libs/beregningsflyt/): `Beregningsflyt.beregn` |
| Jobbe med beregningsmotorene for ytelse, skatt og trekk | [`beregning`](../../../libs/beregning/): `Beregningsmotor` og tilhørende beregningstyper |
| Lese oppdrag fra XML eller JSON og bygge oppdragstidslinjer | [`oppdrag`](../../../libs/oppdrag/README.md): `Oppdrag.fraXml` og `Oppdrag.fraJson` fra `libs.oppdrag`, ikke den interne oppdragsmodellen i `libs.beregning.oppdrag` |
| Bruke felles identifikatorer, skattekort eller stormaskinberegninger | [`domene`](../../../libs/domene/): underpakkene i `libs.domene` |
| Jobbe med datoperioder og tidslinjer | [`tid`](../../../libs/tid/): `Periode`, `Tidslinje` og `Tidslinjesamling` |
| Opprette en Ktor HTTP-klient | [`http`](../../../libs/http/): `HttpClientFactory` |
| Sette opp datakilde, helsesjekk eller Flyway | [`jdbc`](../../../libs/jdbc/): `Jdbc.initialize`, `isHealthy` og `migrate` |
| Bruke felles JSON-oppsett og serialiseringstyper | [`kotlinx`](../../../libs/kotlinx/): `KotlinxJson` og serialiseringstypene i `Serdes.kt` |
| Logge | [`log`](../../../libs/log/): `openLogger` for logger uten sensitive opplysninger. Følg loggreglene i [`AGENTS.md`](../../../AGENTS.md). |
| Sende eller motta meldinger over IBM MQ | [`mq`](../../../libs/mq/): `MQ`, `DefaultMQProducer` og `DefaultMQConsumer` |
| Validere innkommende JWT-er i Ktor | [`authentication`](../../../libs/authentication/): bruk eksisterende appoppsett som referanse for `jwt` |
| Sjekke tilgang på en rute etter autentisering | [`authorization`](../../../libs/authorization/): `requireAccess` |
| Hente et Entra ID-token for et utgående kall | [`token-client`](../../../libs/token-client/): `AzureTokenClient` fra `libs.tokenclient` |

[`beregningcontext`](../../../libs/beregningcontext/) tilbyr `BeregningContext` fra pakken `libs.beregningcontext`. Klassen har foreløpig ingen egenskaper eller metoder.

## Koble biblioteket til konsumenten

- Deklarer prosjektavhengigheten i konsumentens `build.gradle.kts`, for eksempel `implementation(project(":libs:tid"))`. `libs.*` i en Gradle-fil er versjonskatalogen, ikke de interne Kotlin-pakkene.
- Bruk `implementation` som standard. Bruk `api` når konsumentene trenger typene fra avhengigheten i modulens offentlige API. Behold tilsiktede `api`-koblinger, som når `beregningsflyt` eksponerer typer fra `beregning` og `oppdrag`.
- `http` eksponerer `HttpClient`, men ikke CIO, `ContentNegotiation` eller Ktors JSON-plugin. `log` eksponerer SLF4J, men ikke Logback. Deklarer disse avhengighetene direkte hvis du bruker dem utenfor biblioteket.
- Bruk `testImplementation` for avhengigheter som bare brukes i tester. For delte testfixtures kan du bruke `testImplementation(testFixtures(project(":libs:mq")))`, slik `apps/trekk` gjør.
- Gjenbruk det offentlige API-et fremfor å kopiere implementasjonen eller åpne interne typer. Behold appspesifikke regler, konfigurasjon og oppsett i appen som eier dem. Biblioteker skal ikke avhenge av apper.
- Når du endrer et offentlig API i et bibliotek, sjekk kallsteder i både `apps/` og `libs/`. Test biblioteket og konsumentene endringen påvirker. Følg [gradle-oppsett](../gradle-oppsett/SKILL.md) for bygg og verifisering.

## Oppdater skills når funksjonaliteten kan endres

Oppdater alltid denne skillen i samme endring som en endring i `libs/` som kan påvirke funksjonaliteten, også når API-signaturen er uendret. Beskriv hva konsumentene må vite, for eksempel endret oppførsel, nye forutsetninger eller hvordan biblioteket håndterer feil. Oppdater også andre skills som beskriver den berørte funksjonaliteten. Rene formaterings- og dokumentasjonsendringer krever ingen oppdatering.
