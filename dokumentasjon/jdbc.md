# JDBC-bibliotek og migreringer

`libs/jdbc` samler oppsett av tilkoblingspool med HikariCP, databasesjekk,
migreringer med Flyway og korutinebaserte Jdbi-transaksjoner. Appen oppretter
poolen, kjører migreringene ved oppstart og lukker poolen når appen stopper.
Kotliquery og appens spørringer ligger utenfor libben.

## Felles transaksjonshåndtering

Beregningsplattformen bruker ett suspenderende API: `JdbiTransactions`
implementerer `Transactions`. Appen deler én instans mellom modulene.
Kalleren setter transaksjonsgrensen med `transaction`, og repositoriene henter
aktivt `Handle` med `Transactions.currentTransaction()`, uten å få det som
parameter. De gamle `TransactionProvider`-klassene og `BlockingTransactions`
er fjernet.

Repositorier og lytterkjeder som bruker databasen, er suspenderende.
De eksisterende grensene for database- og MQ-transaksjoner er beholdt.
Synkrone JMS-callbacker bruker `runBlocking` ved inngangen og venter på at
behandlingen fullføres før callbacken returnerer. Det er en grense mot
JMS-biblioteket, ikke en alternativ transaksjonsimplementasjon.
Trekk bruker fortsatt sin separate Kotliquery-løsning.

## Ta libben i bruk

Legg til avhengigheten i appens `build.gradle.kts`:

```kotlin
implementation(project(":libs:jdbc"))
```

Libben gir tilgang til HikariCP og Flyway. PostgreSQL-driveren og Flyways
PostgreSQL-støtte følger med ved kjøring. Appen legger selv til Kotliquery og
eventuell metrikk.

Hovedappen og Trekk oppretter poolen i `Application.initializeDatabase()`:

```kotlin
val dataSource = Jdbc.initialize(
    config = postgresProperties.toJdbcConfig(),
) {
    poolName = postgresProperties.name
    metricsTrackerFactory = MicrometerMetricsTrackerFactory(Metrics.prometheusMeterRegistry)
}

monitor.subscribe(ApplicationStopped) {
    dataSource.close()
}
```

`toJdbcConfig()` ligger i appens `PostgresProperties`, ikke i libben. Metoden bruker
eksplisitt JDBC-URL hvis den finnes, ellers bygger den URL fra host, port og
databasenavn. Brukernavn og passord kommer fra appens konfigurasjon.

Send samme `DataSource` videre til tjenestene som trenger den. Ikke opprett en
egen pool per modul. Databasesjekken `dataSource.isHealthy()` låner en forbindelse,
validerer den og leverer den tilbake til poolen.

## Korutinebaserte transaksjoner

`libs.jdbc.Transactions` tilbyr transaksjoner som følger korutinekonteksten
gjennom suspensjon og sekvensielle trådbytter:

```kotlin
interface Transactions {
    suspend fun <T> transaction(block: suspend () -> T): T

    companion object {
        suspend fun currentTransaction(): Handle
        suspend fun setRollbackOnly()
    }
}
```

Opprett `JdbiTransactions(dataSource)` med appens eksisterende `DataSource`.
Instansen eier ingen executor eller tilkoblingspool og trenger ikke lukkes.
Appen må stoppe konsumentene og la pågående arbeid avsluttes før poolen lukkes.

Den ytterste transaksjonen kjører i `withContext(Dispatchers.IO)`.
Jdbis Kotlin-funksjon `inTransactionUnchecked` delegerer til `inTransaction`,
som eier åpning og lukking av handle, start av transaksjonen, commit og
rollback ved exceptions. «Unchecked» gjelder Java-typeparameteren for exceptions,
ikke at feil ignoreres.

Inne i callbacken forbinder `runBlocking` Jdbi med den suspenderende blokken.
Kallerens jobb og øvrige kontekst videreføres, men dispatcheren fjernes slik
at blokken som standard bruker `runBlocking` sin lokale hendelsesløkke på
IO-arbeideren. Dermed sendes ikke arbeidet tilbake til en dispatcher som
venter på at callbacken skal returnere. Kansellering sjekkes før retur til Jdbi.
JDBC-kallene og ventingen i `runBlocking` er fortsatt blokkerende.
Hver ytre transaksjon opptar en IO-arbeider til den er ferdig. Løsningen er
valgt for dagens moderate samtidighet, ikke for ubegrenset parallell behandling.

Jdbis eksperimentelle `KotlinPlugin(enableCoroutineSupport = true)` og
`inCoroutineContext` viderefører handle ved suspensjon og trådbytte.
Applikasjonens egen kontekst holder bare eierskap, levetid og rollback-markør.

### Transaksjonsgrense og statisk oppslag

Provider-instansen trengs ved transaksjonsgrensen, ikke i repositoriene.
`Transactions.currentTransaction()` er et statisk tilgjengelig oppslag via
`companion object`. Funksjonen er suspenderende for å lese den kallende
korutinens kontekst; den åpner ingen forbindelse.

Eksemplet viser samme mønster som repositoriene i beregningsplattformen:

```kotlin
object EksempelRepository {
    suspend fun hentDatabaseTid(): java.time.OffsetDateTime =
        Transactions.currentTransaction()
            .createQuery("SELECT CURRENT_TIMESTAMP")
            .mapTo(java.time.OffsetDateTime::class.java)
            .one()
}

suspend fun hentDatabaseTid(transactions: Transactions): java.time.OffsetDateTime =
    transactions.transaction {
        EksempelRepository.hentDatabaseTid()
    }
```

Oppslaget krever ingen provider eller transaksjonsparametere gjennom
tjenestekontraktene. Det kaster `TransactionUnavailableException` når
transaksjonen mangler, er lukket, avsluttet eller ikke lenger aktiv.
En bevart kontekst etter fullføring gir ikke tilgang til en gammel transaksjon.
Oppslaget faller aldri tilbake til et trådlokalt håndtak.

Hovedappens HTTP-feilhåndtering oversetter
denne exceptionen til `503 Service Unavailable` med en generell melding uten
SQL, stacktrace eller personopplysninger.

### Levetid, nesting og feil

Det ytterste `transaction`-kallet åpner en handle (Se Handle i JDBI) og starter én transaksjon.
Normal fullføring gir én commit, med mindre transaksjonen er markert for
rollback. Resultatet returneres etter rollback og lukking av handle.
Ved rollback-markør kaller implementasjonen `handle.rollback()` før
Jdbi-callbacken returnerer; Jdbi gjør da ingen commit.
Nestede kall gjennom samme provider deler handle og transaksjonstilstand.
De åpner ingen ny forbindelse og utfører ingen selvstendig commit.
Nesting gjennom en annen provider avvises.

Savepoints-støtte har enda ikke blitt introdusert fordi
det ikke har vært nødvendig enda.

Det er ansvaret til utvikler å sørge for at transaksjoner/handle/åpne JDBC-objekter
ikke forsvinner ut av blokka definert av transaction-kallet som laget transaksjonen/handle.

Exceptions som forlater den ytterste blokken, fører til
rollback, og exception sendes videre. Kansellering behandles på samme måte
og må ikke fanges som en vanlig forretningsfeil eller sendes til BOQ.

Biblioteket forsøker ikke transaksjonsblokken på nytt automatisk ved kollisjoner. JDBI har
støtte for slikt som kan introduseres når det blir nødvendig (`SerializableTransactionRunner`).

### Rollback uten exception

Bruk `Transactions.setRollbackOnly()` når en forretningsmessig avvisning skal rulle tilbake
databaseendringer uten å kaste en exception:

Metoden er statisk tilgjengelig via samme `companion object` som
`currentTransaction()` og markerer transaksjonen i den kallende korutinens
kontekst. Den krever ingen provider-instans. Manglende, avsluttet eller lukket
transaksjon gir `TransactionUnavailableException`; kansellering sendes videre
uendret, som ved `currentTransaction()`.

```kotlin
sealed interface Resultat {
    data object Godkjent : Resultat
    data object Avvist : Resultat
}

suspend fun behandle(
    transactions: Transactions,
    lagre: suspend () -> Unit,
    godkjent: suspend () -> Boolean,
): Resultat =
    transactions.transaction {
        lagre()
        if (!godkjent()) {
            Transactions.setRollbackOnly()
            return@transaction Resultat.Avvist
        }
        Resultat.Godkjent
    }
```

Markeringen av rollback avbryter ikke blokken og ruller ikke tilbake umiddelbart.
Rollback skjer når den ytterste blokken returnerer. Markeringen deles
av alle nestede kall, kan settes flere ganger og kan ikke fjernes. Den gjelder
hele transaksjonen, også skriving som eventuelt skjer etter markeringen.

Etter vellykket rollback og opprydding returneres blokkens vanlige,
typede resultat.

Exceptions som fanges inne i blokken, markerer ikke automatisk transaksjonen for rollback.
La exception forlate blokken eller kall `Transactions.setRollbackOnly()`.

## Standardverdier

| Innstilling | Standard i libben |
|---|---|
| Maksimalt antall forbindelser | 3 |
| Minste antall ledige forbindelser | 1 |
| Levetid for ledige forbindelser (`idleTimeout`) | 5 minutter |
| Maksimal levetid for forbindelser (`maxLifetime`) | 30 minutter |
| Ventetid på forbindelse (`connectionTimeout`) | 2 sekunder |
| Tidsgrense for validering (`validationTimeout`) | 1 sekund |
| Tidsgrense ved pooloppstart (`initializationFailTimeout`) | 30 sekunder |
| Migreringsskjema | `public` |
| Migreringsmappe | `classpath:db/migration` |
| Manglende migreringsmappe | Gir feil |
| Ugyldige migreringsfilnavn | Gir feil |

Poolinnstillinger kan overstyres i blokken til `Jdbc.initialize`. Migreringsvalg
kan overstyres i blokken til `migrate`. Libben bruker ellers Flyways
standardverdier, blant annet at eldre versjoner ikke kjøres etter nyere versjoner
(`outOfOrder = false`).

## Trekk bruker standardmappen og public

Trekk har migreringsfilene under:

```text
apps/trekk/src/main/resources/db/migration/
```

Appen trenger derfor bare:

```kotlin
dataSource.migrate()
```

Flyway registrerer migreringene i `public.flyway_schema_history`.

## Skattekort bruker egen mappe og eget skjema

Migreringsfilene ligger i skattekort-modulen:

```text
apps/beregningsplattform/skattekort/
  src/main/resources/db/migration/skattekort/
    V1__init.sql
```

Hovedappen har avhengighet til modulen og finner ressursene i modulens jar-fil.
Skattekort-modulen kaller den injiserte migreringsfunksjonen ved opprettelse:

```kotlin
migrate("skattekort", "classpath:db/migration/skattekort")
```

Flyway oppretter skjemaet hvis det mangler og databasebrukeren har nødvendige
rettigheter. Historikken ligger i `skattekort.flyway_schema_history`.
Eksempelfilen `V1__init.sql` kjører bare `SELECT 1;`. Den oppretter ingen
forretningstabell.

## Hvorfor har hver modul sin egen mappe?

Mappen trenger ikke hete akkurat `db/migration/skattekort`. Det er en navnekonvensjon
vi bruker for å skille modulenes migreringsfiler.

Flyway søker på appens samlede classpath, også i jar-filer fra modulene, og søker
rekursivt under valgt mappe. Det finnes ingen automatisk kobling mellom
Gradle-modulen `skattekort` og migreringsfilene Flyway velger.

Hvis både skattekort og en modul `abc` legger hver sin `V1` under
`db/migration`, vil et søk på rotmappen finne begge. Da får Flyway to migreringer
med samme versjon i samme migreringskjøring.

Bruk derfor en unik mappe og et eksplisitt kall for hver modul:

```text
skattekort/src/main/resources/db/migration/skattekort/V1__init.sql
abc/src/main/resources/db/migration/abc/V1__init.sql
```

```kotlin
dataSource.migrate(schema = "skattekort") {
    locations("classpath:db/migration/skattekort")
}
dataSource.migrate(schema = "abc") {
    locations("classpath:db/migration/abc")
}
```

`abc` er et eksempel, ikke en modul som er satt opp her.

| Valg | Bestemmer |
|---|---|
| `locations(...)` | Hvilke SQL-filer Flyway leser |
| `schema = ...` | Standardskjema for migreringen og plassering av Flyway-historikken |

Skjema og mappe trenger ikke ha samme navn. Å angi bare `schema = "skattekort"`
endrer ikke standardmappen. Et skjema filtrerer heller ikke hvilke filer Flyway
leser. Libben binder migreringen til datakilden og skjemaet etter at
konfigurasjonsblokken har kjørt.

Separate mapper og skjemaer lar modulene ha hver sin `V1` og egen historikk.
De deler fortsatt database og tilkoblingspool. Skjemaoppsettet erstatter ikke
tilgangskontroll.

## Filnavn og kjøring

Versjonerte migreringer følger Flyways format:

```text
V1__opprett_tabell.sql
V2__legg_til_kolonne.sql
```

Bruk stor `V`, en unik versjon i det aktuelle migreringsoppsettet, to understreker,
en beskrivelse og filendelsen `.sql`. Datobaserte versjoner som
`V1__trekk_vedtak.sql` er også gyldige. Flyway støtter dessuten
`R__beskrivelse.sql` for repeterbare migreringer som kjøres på nytt når innholdet
endres.

Ikke endre innhold, navn eller versjon på en migrering som allerede er kjørt i et
felles miljø. Legg til en ny versjon. Flyway bruker historikken og sjekksummen til
å kontrollere tidligere kjørte migreringer.

Hvis to appinstanser migrerer samme skjema samtidig, bruker Flyway låsing slik at de
ikke utfører samme versjonerte migrering parallelt. Ved feil kaster libben
unntaket videre, og oppstartskallet fullføres ikke. PostgreSQL ruller tilbake den
feilende SQL-migreringen når den kjører i en transaksjon. Tidligere fullførte
migreringer blir stående. Migrering av flere moduler er ikke én felles
transaksjon.

## Kode

- [JDBC-libben](../libs/jdbc/src/main/kotlin/no/nav/utbetaling/beregning/jdbc/Jdbc.kt)
- [Oppstart i hovedappen](../apps/beregningsplattform/src/main/kotlin/no/nav/utbetaling/beregning/beregningsplattform/Application.kt)
- [Oppstart i Trekk](../apps/trekk/src/main/kotlin/no/nav/utbetaling/beregning/trekk/Application.kt)
- [Skattekort-migreringen](../apps/beregningsplattform/skattekort/src/main/resources/db/migration/skattekort/V1__init.sql)

### Appendiks: Beslutning og vurderte alternativer for transaksjonshåndtering i JDBI

Under introduksjon av transaksjonshåndtering for JDBI ble følgende alternativer vurdert når det ble tydelig
at default oppsett av JDBI ville føre til at vi mistet transaksjonen under http-kall der vi brukte ktor sin
http-klient:

| Alternativ | Vurdering og utfall |
|---|---|
| Alle eksterne kall utenfor transaksjoner | For begrensende for ønsket flyt; ville kreve endret sekvensdiagram og mer outbox-trafikk. Ikke valgt. |
| Sende transaksjonsobjekter eksplisitt | Tydelige avhengigheter, men mer parameterføring gjennom lagene. Ikke valgt; én stemme. |
| Jdbis eksperimentelle korutinekontekst | Beholder Ktor og suspenderende kall uten transaksjonsobjekter gjennom tjenestekontraktene. Valgt; sju stemmer. |
| Bytte Ktors HTTP-klient med en blokkerende klient | Ville ta applikasjonen videre bort fra en reaktiv modell. Ikke valgt. |
| Forlate korutiner til fordel for tråd per forespørsel, for eksempel med Spring | Ville innebære et større rammeverks- og arkitekturbytte. Ikke valgt; to stemmer. |

Teamet aksepterer risikoen ved eksperimentell Jdbi-støtte. Ved oppgraderinger må
regresjonstestene fortsatt dekke isolasjon mellom uavhengige arbeidere,
suspensjon, trådbytte, nesting, kansellering, eksplisitt tilbakeføring og
opprydding ved feil, samt kompatibilitetsbroen og HTTP-feilhåndteringen.
