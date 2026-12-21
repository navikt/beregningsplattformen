# Beregningsplattformen

Beregningsplattformen mottar oppdrag og beregner utbetalinger for Navs økonomiplattform.

## Kom i gang

Gradle-modulene bruker Kotlin på JDK 25. Backend bruker Ktor. Databasetestene som bruker Testcontainers, trenger en lokal Docker-runtime.

Kjør fra repoets rot:

```sh
./gradlew build                      # Bygger appene og bibliotekene, kjører tester og sjekker kodestil med ktlint
./gradlew :build-logic:test          # Kjører egne tester for Gradle-logikken, blant annet modulvalg og deploymiljøer
```

## Struktur

```text
.
├── apps/
│   ├── beregningsplattform/         # hovedapp
│   │   ├── oppdragsmottak/          # mottak og lagring av oppdrag
│   │   ├── beregningsmottak/        # mottak av stormaskinberegninger
│   │   ├── beregningssammenlikner/  # sammenlikning av beregninger
│   │   └── skattekortmottak/        # bestilling og mottak av skattekort
│   ├── trekk/                       # mottak og lagring av trekkvedtak
│   └── lab/                         # testverktøy for funksjonelle tester
│       ├── backend/
│       └── frontend/
│
├── libs/
│   ├── authentication/              # validering av innkommende JWT-er og Ktor-oppsett for autentisering
│   ├── authorization/               # tilgangssjekker for Ktor-ruter
│   ├── beregning/                   # beregningsmotorer for ytelser, skatt og trekk
│   ├── beregningcontext/            # BeregningContext
│   ├── beregningsflyt/              # bygger beregningsgrunnlag per periode og kjører beregningsmotorene
│   ├── domene/                      # felles domenemodeller
│   ├── http/                        # felles Ktor HTTP-klient
│   ├── jdbc/                        # databasetilkoblinger, helsesjekk og Flyway-migreringer
│   ├── kotlinx/                     # JSON-oppsett og serialisering av datoer, tidspunkter og UUID-er
│   ├── log/                         # logging, JSON-koding og sending til sikkerlogg
│   ├── mq/                          # produsenter og konsumenter for IBM MQ
│   ├── oppdrag/                     # leser oppdrag fra XML eller JSON og bygger tidslinjer
│   ├── tid/                         # datoperioder og tidslinjer
│   └── token-client/                # henting og caching av utgående Entra ID-tokens
│
├── build-logic/                     # felles Gradle-konvensjoner og oppgaver for modul- og deployvalg
├── gradle/                          # Gradle Wrapper og versjonskatalog
└── dokumentasjon/                   # prosjektdokumentasjon
```

![Oversiktsdiagram for beregningsplattformen](beregningsplattformen.png)

## GitHub Actions og deploy

Appene deployes til Nais. Se [workflow-dokumentasjonen](.github/workflows/README.md) for hvilke moduler som testes, hvordan deploymiljøene velges og hvordan du starter en manuell deploy.

## Henvendelser

Opprett et issue på GitHub hvis du har spørsmål om koden eller prosjektet.
Interne henvendelser kan sendes i Slack-kanalen [#utbetaling](https://nav-it.slack.com/archives/CKZADNFBP).

Koden har [MIT-lisens](LICENSE).