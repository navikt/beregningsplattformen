# Skattekortbestilling via jobbkø

**Forslag, ikke implementert.** Oppdragsmottak legger skattekortbestillinger i en PostgreSQL-kø via `job-task`. Skattekort håndterer bestillingene etter at oppdraget er akseptert. Komponentene deler en jobbkontrakt og trenger ikke å kalle hverandre.

I [dagens oppsett](../apps/beregningsplattform/src/main/kotlin/apps/beregningsplattform/DevApplication.kt) sender `DevApplication.kt` funksjonsreferansen `skattekortInternalService::bestillSkattekort` til Oppdragsmottak. Kallet registrerer en lokal bestilling, men sender den ikke til skattekorttjenesten. I forslaget under trengs ikke denne funksjonsreferansen.

## Slik går en bestilling gjennom køen

```mermaid
sequenceDiagram
    participant O as Oppdragsmottak
    participant J as job-task
    participant D as PostgreSQL
    participant R as TaskRunner
    participant S as Skattekort
    participant E as Skattekorttjenesten

    O->>O: Finn person og inntektsår fra oppdragstidslinjen

    rect rgb(233, 241, 252)
        Note over O,D: Samme databasetransaksjon
        O->>D: Lagre oppdraget som akseptert
        O->>J: Legg skattekortbestilling i kø
        J->>D: Lagre jobb med teknisk status KLAR
        O->>D: Commit
    end

    R->>D: Poll og plukk en klar jobb etter commit
    R->>S: Kjør handleren for skattekortbestilling
    S->>S: Sjekk om bestillingen trengs eller allerede er sendt

    alt Bestillingen må sendes
        S->>D: Opprett eller gjenbruk OPPRETT_BESTILLING i skattekort.bestilling
        S->>E: Send skattekortbestilling
        alt Tjenesten bekrefter bestillingen
            E-->>S: Vellykket svar
            S->>D: Sett SKATTEKORT_BESTILT i skattekort.bestilling
            S-->>R: Fullført
            R->>D: Marker jobben som FERDIG
        else Kallet feiler eller svaret uteblir
            S-->>R: Meld feil
            R->>D: Registrer feil og planlegg omkjøring hvis forsøk gjenstår
            Note over D,S: Bestillingen står i OPPRETT_BESTILLING
        end
    else Det trengs ikke en ny bestilling
        S-->>R: Fullført uten ny sending
        R->>D: Marker jobben som FERDIG
    end
```

Hvis transaksjonen rulles tilbake, lagrer databasen verken aksepten eller jobben. Når transaksjonen er committet, finner `TaskRunner` jobben ved polling. Det trengs ikke et eget signal.

## Hvem eier hva

| Komponent | Ansvar |
| --- | --- |
| Oppdragsmottak | Bruker dagens utledning av person og inntektsår. Legger jobben i kø via en typesikker kontrakt, uten å lese eller skrive i Skattekorts skjema. |
| `job-task` | Eier jobbkontrakten og jobbskjemaet, der fødselsnummer og inntektsår lagres. Bruker [`libs:task` fra PR #118](https://github.com/navikt/beregningsplattformen/pull/118) til å lagre og kjøre jobber. |
| Skattekort | Eier bestillingsstatus i `skattekort.bestilling` og reglene for når en bestilling trengs. Sender med eksisterende klient. Leser ikke Oppdragsmottaks tabeller. |
| `DevApplication.kt` | Kobler sammen modulene og registrerer Skattekort-handleren. |

## Hvilken funksjon kaller hvem

Heltrukne piler viser metodekall eller databaseoperasjoner. Den stiplede pila viser spørringen runneren gjør senere. Oppdragsmottak kaller ikke Skattekort.

```mermaid
flowchart TD
    subgraph app["Appen · DevApplication.kt"]
        dev["devApplication()"]
    end
    subgraph oppdrag["Oppdragsmottak"]
        lagre["Oppdragslagrer.kt<br/>DatabaseOppdragslagrer.lagreOppdrag()"]
    end
    subgraph job["job-task"]
        liv["JobTask.kt<br/>JobTask.start() / stop()"]
        ko["SkattekortJobber.kt<br/>SkattekortJobber.leggIKø()"]
    end
    subgraph lib["libs:task · PR #118"]
        repo["TaskRepository.kt<br/>TaskRepository.leggTil()"]
        runner["TaskRunner.kt<br/>plukkOgKjorBatch() → kjorTask()"]
        registry["TaskRegistry.kt<br/>TaskRegistry.parse()"]
    end
    subgraph skatt["Skattekort"]
        registrer["Skattekort.kt<br/>bestillSkattekortTaskType()"]
        konstruer["BestillSkattekortTask.kt<br/>BestillSkattekortTaskType.konstruer()"]
        utfor["BestillSkattekortTask.kt<br/>BestillSkattekortTask.utfor()"]
        service["SkattekortService.kt<br/>behandleJobbestilling()"]
        send["SkattekortKlient.kt<br/>bestillSkattekort()"]
    end

    dev -->|"ved oppsett"| registrer
    dev -->|"ved start og stopp"| liv
    liv --> runner
    lagre -->|"samme Handle som lagrer aksepten"| ko
    ko --> repo
    repo --> db[("PostgreSQL · jobbskjema")]
    runner -.->|"poller etter commit"| db
    runner -->|"slår opp jobbtype"| registry
    runner -->|"kaller konstruer() på valgt type"| konstruer
    runner -->|"kaller utfor() med TaskInput"| utfor
    utfor --> service
    service -->|"hvis bestillingen trengs"| send
```

## Kodeskisse og filplassering

Stiene under er relative til `apps/beregningsplattform/`, unntatt filene fra `libs:task`. Utsnittene viser koblingene. De utelater blant annet migrering, payload-koding og reglene for omkjøring.

### Oppsett ved oppstart

`src/main/kotlin/apps/beregningsplattform/DevApplication.kt` oppretter køklienten som Oppdragsmottak får i konstruktøren. Appen kan registrere flere `TaskType`-objekter i `listOf(...)`, men runneren velger **én** for hver jobb. Hver type må ha et unikt navn i `type`.

```kotlin
val skattekortJobber = SkattekortJobber()
val registry = TaskRegistry(listOf(skattekort.bestillSkattekortTaskType()))
val jobTask = JobTask(dataSource, registry, antallWorkere = 1)
```

`job-task/src/main/kotlin/apps/beregningsplattform/jobtask/JobTask.kt` eier runneren. `DevApplication.kt` kaller `jobTask.start()` ved `ApplicationStarted` og `jobTask.stop()` ved `ApplicationStopping`, før Skattekort lukker klienten sin. Én worker er et eksempel. Antallet må passe med den delte databasepoolen.

```kotlin
class JobTask(dataSource: DataSource, registry: TaskRegistry, antallWorkere: Int) {
    private val runner = TaskRunner(dataSource, registry, antallWorkere = antallWorkere)

    fun start() = runner.start()

    fun stop() = runner.stop()
}
```

### Oppdragsmottak legger jobben i kø

`oppdragsmottak/src/main/kotlin/apps/beregningsplattform/oppdragsmottak/Oppdragsmottak.kt` tar imot `SkattekortJobber` i stedet for funksjonsreferansen. Den gir objektet videre til `DatabaseOppdragslagrer` i `intern/Oppdragslagrer.kt`. Dette utsnittet ligger i `lagreOppdrag()`, etter at oppdraget er lagret som akseptert, men før transaksjonen committes:

```kotlin
finnSkattekortbehov(oppdrag.oppdragstidslinje, innevaerendeAar)
    .forEach { (person, år) ->
        skattekortJobber.leggIKø(this, person, år)
    }
```

`job-task/src/main/kotlin/apps/beregningsplattform/jobtask/SkattekortJobber.kt` eier jobbtypen og formatet for payload. `leggIKø()` bruker transaksjonen den får fra Oppdragsmottak. Den åpner ikke en ny:

```kotlin
const val BESTILL_SKATTEKORT = "bestill-skattekort"

class SkattekortJobber {
    fun leggIKø(tx: Handle, person: Personidentifikator, inntektsår: Year) {
        check(tx.isInTransaction) { "Køinnlegg krever en aktiv transaksjon" }
        TaskRepository(tx).leggTil(
            TaskInput(
                type = BESTILL_SKATTEKORT,
                payload = kodBestilling(person, inntektsår),
            ),
        )
    }
}
```

`TaskRepository` i #118 bruker tabellnavn uten skjema. Oppsettet må derfor sørge for at både `Handle` fra Oppdragsmottak og runnerens egne tilkoblinger finner tabellene i jobbskjemaet.

### Runneren velger og kjører Skattekort-handleren

[`libs/task/src/main/kotlin/no/nav/beregning/task/TaskRunner.kt` i #118](https://github.com/navikt/beregningsplattformen/blob/888808fe959ec16d846f88354bf19fbd595aabb8/libs/task/src/main/kotlin/no/nav/beregning/task/TaskRunner.kt) har allerede oppslaget og metodekallet. `kjorTask()` gjør dette etter at runneren har plukket en jobb:

```kotlin
val type = registry.parse(record.type)
val task = type.konstruer()
task.utfor(record.toInput())
```

`skattekort/src/main/kotlin/apps/beregningsplattform/skattekort/Skattekort.kt` gir appen jobbtypen med `fun bestillSkattekortTaskType(): TaskType = BestillSkattekortTaskType(service)`. Implementasjonen av jobbtypen og handleren kan ligge sammen i `intern/BestillSkattekortTask.kt`:

```kotlin
internal class BestillSkattekortTaskType(
    private val service: SkattekortService,
) : TaskType {
    override val type = BESTILL_SKATTEKORT
    override val navn = "Bestill skattekort"
    override val beskrivelse = "Bestiller skattekort for person og inntektsår"

    override fun konstruer(): Task = BestillSkattekortTask(service)
}

internal class BestillSkattekortTask(
    private val service: SkattekortService,
) : Task {
    override fun utfor(input: TaskInput) {
        service.behandleJobbestilling(dekodBestilling(input.payload))
    }
}
```

`dekodBestilling()` hører til den delte jobbkontrakten i `job-task`. Den skal ikke ta med payload i feilmeldinger. `behandleJobbestilling()` er en foreslått metode i Skattekorts `intern/SkattekortService.kt`. Skattekort sjekker behovet, lagrer bestillingsstatus i eget skjema og bruker `SkattekortKlient.bestillSkattekort()` til å sende. Runneren kjenner bare `TaskType` og `Task`. Den trenger ingen import fra Skattekort.

## Status og omkjøring

`OPPRETT_BESTILLING` betyr at bestillingen venter på behandling. `SKATTEKORT_BESTILT` betyr at skattekorttjenesten har bekreftet bestillingen, ikke at skattekortet er mottatt. `FERDIG` og `FEILET` er tekniske jobbstatuser. En jobb kan være `FERDIG` uten ny sending, for eksempel når skattekortet allerede finnes. Hvilken bestillingsstatus vi skal lagre i det tilfellet, er åpent.

Hvis tjenesten mottar bestillingen, men svaret uteblir, kan `TaskRunner` kjøre den samme jobben igjen. Før implementering må vi avklare om bestillingsendepunktet tåler duplikater, og hvordan driftsteamet finner jobber som har brukt opp forsøkene sine. Vi må også avklare tilgang og sletting for fødselsnummer i jobbskjemaet. `libs:task` kopierer i dag payload til arkivet. Fødselsnummer skal ikke ligge i jobblogger eller metrikker.