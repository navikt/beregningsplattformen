# Beregningsplattformen

![img](beregningsplattformen.png)

## Struktur

```
.
├── apps/
│   ├── beregningsplattform  # hovedapp
│   │   ├── oppdragsmottak   # mottak og lagring av oppdrag
│   │   ├── beregningsmottak # mottak av stormaskinberegninger (under utvikling)
│   │   └── skattekort       # bestilling og mottak av skattekort
│   ├── trekk                # mottak og lagring av trekkvedtak
│   └── lab                  # testverktøy for funksjonelle tester
│       ├── backend
│       └── frontend
│
├── libs/
│   ├── auth                 # validering av innkommende JWT-er og Ktor-oppsett for autentisering
│   ├── beregning            # beregningsmotorer for ytelser, skatt og trekk
│   ├── beregningsflyt       # bygger beregningsgrunnlag per periode og kjører beregningsmotorene
│   ├── domene               # felles domenemodeller for beregning og skattekortmodulen
│   ├── http                 # felles Ktor HTTP-klient med JSON-støtte, tidsavbrudd og nye forsøk
│   ├── jdbc                 # databasetilkoblinger med HikariCP, helsesjekk og Flyway-migreringer
│   ├── kotlinx              # JSON-oppsett og serialisering av datoer, tidspunkter og UUID-er
│   ├── log                  # logging, JSON-koding av logghendelser og TCP-sending til sikkerlogg
│   ├── mq                   # produsenter og konsumenter for IBM MQ med transaksjoner og tracing
│   ├── oppdrag              # leser oppdrag fra XML/JSON og bygger utbetalings- og simuleringstidslinjer
│   ├── tid                  # datoperioder og tidslinjer med operasjoner for å kombinere dem
│   └── token-client         # henting og caching av utgående Entra ID-tokens
│
└── dokumentasjon/           # intern dokumentasjon
```

`oppdragsmottak`, `beregningsmottak` og `skattekort` er egne Gradle-moduler som kjøres i hovedappen.

Skattekortmodellen ligger i `domene.skattekort` i `libs:domene`.
Et skattekort må ha `personident` med 11 sifre. `SkatteKonto` og
extension-funksjonen `Skattekort.skattekonto()` ligger fortsatt i `libs:beregning`.

## Autentisering

Hovedappen bruker `libs:auth` til å sette opp Ktor-autentisering og validere innkommende tokens.
`TokenValidationConfig` angir forventet audience, issuer og JWKS-adresse.

Moduler som skal kalle eksterne systemer, bruker `libs:token-client` uten å avhenge av `libs:auth`.
Hovedappen oppretter `AzureTokenClient` med `AzureTokenClientConfig` og sender klienten til modulene
som trenger den, for eksempel `skattekort`. Hovedappen eier også levetiden til HTTP-klienten for tokenhenting.

## Henvendelser

Spørsmål om koden eller prosjektet kan stilles som issues her på GitHub.
Interne henvendelser kan sendes i Slack-kanalen [#utbetaling](https://nav-it.slack.com/archives/CKZADNFBP).