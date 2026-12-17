# libs:jobb

Asynkron jobbkø for apper i beregningsplattformen. Lagrer jobber i Postgres med JDBI, plukker dem i batch og kjører dem i bakgrunnen. Inspirert av [motor](https://github.com/navikt/aap-kelvin-komponenter/tree/main/motor).

## Kom i gang

Legg modulen til i appen:

```kotlin
dependencies {
    implementation(project(":libs:jobb"))
}
```

Appen eier datakilden og Flyway. Har appen allerede en migreringssekvens, legger den jobbtabellene inn i den sekvensen, slik `apps/trekk` gjør i V5. For en app uten egne migreringer kan Flyway kjøre bibliotekets skript direkte:

```kotlin
Flyway.configure()
    .dataSource(dataSource)
    .locations("classpath:no/nav/beregning/task/db/migration")
    .load()
    .migrate()
```

Registrer jobbtypene dine og start motoren:

```kotlin
val register = Jobbregister(listOf(SendOppdragJobb))
val motor = Jobbmotor(dataSource, register).apply { start() }
// ved nedstenging: motor.stop()
```

Legg en jobb i kø i samme transaksjon som forretningsdataene:

```kotlin
jdbi.useTransaction<Exception> { handle ->
    handle.attach(VedtakRepository::class.java).lagre(vedtak)
    JobbRepository(handle).leggTil(Jobbinput(type = "send-oppdrag", payload = xml))
}
```

## Kontrakter du må kjenne

Disse kontraktene hindrer blant annet at jobber går tapt eller får doble sideeffekter.

**Bruk `Handle` fra motoren til databaseskriving.** `Jobb.utfor(input, transaksjon)` får den samme transaksjonen som motoren bruker til å markere jobben `FERDIG`. Skriver du til samme database gjennom denne `Handle`-en, committes endringene og ferdigstatusen samlet. I jobben skal du ikke åpne en egen transaksjon, bytte tråd eller lukke håndtaket.

**`utfor()` må være idempotent.** Køen gir at-least-once. En pod kan krasje etter at en jobb har gjort en ekstern sideeffekt, men før den er markert FERDIG. Da kjøres jobben på nytt. Sender du oppdrag til MQ, må du håndtere duplikater selv, for eksempel med en idempotensnøkkel.

**Legg jobben i kø i konsumentens transaksjon.** Kall `leggTil` i forretningstransaksjonen, slik at en rollback der også fjerner jobben fra køen.

**`reaperTimeout` må være lengre enn tregeste jobb.** Etter et krasj står jobben som PLUKKET til reaperen setter den tilbake til KLAR. Med for kort timeout kan en jobb som fortsatt kjører, bli plukket på nytt. Standardverdien er 30 minutter.

**Ikke logg payload.** `toString` på `Jobbinput` og `Jobbrad` utelater payload. Motoren lagrer exception-type og melding, så ikke legg payload eller andre personopplysninger i en feilmelding.

## Slik virker den

Én poller henter inntil `batchStorrelse` kjøreklare jobber i én kort transaksjon med `FOR UPDATE SKIP LOCKED`, committer dem som PLUKKET og legger dem på en intern kø. En worker-pool kjører hver jobb i sin egen transaksjon. Vellykket kjøring gir FERDIG. Ved feil rulles transaksjonen tilbake, og motoren registrerer FEILET med backoff i en ny transaksjon. En reaper setter fastlåste jobber tilbake til KLAR.

Fordi motoren committer plukkingen før kjøring, holdes ikke plukkelåsen gjennom kjøringen. Etter et krasj må reaperen derfor frigjøre jobben.

Status ligger både som kolonne på `JOBB` (rask plukking) og som append-only logg i `JOBB_HISTORIKK` (full sporbarhet). Hver statusendring skriver begge i samme transaksjon.

## Konfigurasjon

`Jobbmotor` tar disse parameterne:

| Parameter | Default | Beskrivelse |
|-----------|---------|-------------|
| `antallWorkere` | 8 | Tråder som kjører jobber parallelt |
| `batchStorrelse` | 20 | Jobber plukket per runde |
| `pollInterval` | 2 s | Pause mellom runder når det er arbeid |
| `tomKoBackoff` | 10 s | Pause når køen er tom |
| `reaperTimeout` | 30 min | Hvor lenge en jobb kan stå som PLUKKET før den frigjøres |
| `reaperInterval` | 5 min | Hvor ofte reaperen kjører |

Dimensjoner HikariCP-poolen til minst `antallWorkere + 1`.

## Status

Ikke ferdig: metrikker for kølengde, eldste ventende jobb og feilrate.

`JobbLogginfoProvider` kan legge til MDC-loggkontekst. Jobbmotoren oppretter et OpenTelemetry-span per kjøring. Nais kobler dem til OTel-agenten via `GlobalOpenTelemetry`. Lokalt skjer ingenting uten en registrert tracer.

## Team

Eies av beregningsplattformen. {TODO: Slack-kanal}
