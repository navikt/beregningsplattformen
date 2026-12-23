# Trekk-komponenten

[TrekkService](../apps/trekk/src/main/kotlin/apps/trekk/TrekkService.kt)
lagrer trekkvedtak fra Oppdrag Z med perioder og fagområder. Trekkvedtaket opprettes eller oppdateres ut fra ekstern `trekkvedtakId`.
Tjenesten tilbyr også oppslag i gjeldende trekk for en debitor. Den markerer behov for reberegning,
men utfører ikke selve beregningen.

## Meldingsflyt og transaksjoner

[TrekkConsumer](../apps/trekk/src/main/kotlin/apps/trekk/mq/TrekkConsumer.kt)
lagrer råmeldingen som bevis før den dekoder JSON.
`lagreTrekkvedtakBevis` bruker en egen transaksjon og returnerer bevis-IDen.
Samme JMS-meldings-ID gir samme bevis-ID uten å overskrive råmeldingen.
Dette hindrer duplisering av bevis, men hopper ikke over behandlingen ved ny levering.

```mermaid
sequenceDiagram
    participant C as TrekkConsumer
    participant S as TrekkService
    participant DB as PostgreSQL
    C->>S: lagreTrekkvedtakBevis(råmelding, meldingsId)
    S->>DB: Lagre eller finn bevis i egen transaksjon
    DB-->>S: Bevis-ID etter commit
    S-->>C: trekkBevisId
    C->>C: Dekod JSON
    C->>S: lagEllerOppdaterTrekkvedtak(trekk, trekkBevisId)
    S->>S: Valider og normaliser trekkvedtak
    Note over S,DB: Ny databasetransaksjon
    S->>DB: Hent eksisterende trekkvedtak
    S->>DB: Opprett eller oppdater trekkvedtak og tilhørende rader
    S->>DB: Knytt beviset til trekkvedtaket
    S->>DB: Commit
    S-->>C: Ferdig
```

Feil inne i trekkvedtakstransaksjonen gir rollback av vedtaksendringer og beviskobling.
Beviset består fordi det allerede er lagret i en egen transaksjon.
Valideringsfeil før vedtakstransaksjonen starter endrer heller ikke lagret vedtak.

`trekkvedtak_historikk` viser også siste registrerte resultat av behandlingen:

| `lagring_ok` | `feilmelding` | Betydning |
|---|---|---|
| `NULL` | `NULL` | Utfallet er ukjent. Dette gjelder nye bevis før behandling og eksisterende rader fra før V5. |
| `true` | `NULL` | Vedtaket, periodene, fagområdene og beviskoblingen er lagret i samme transaksjon. |
| `false` | Feilbeskrivelse | Behandlingen feilet. JMS-mottaket får rollback. |

Vellykket lagring setter `lagring_ok = true` i vedtakstransaksjonen og fjerner en eventuell
tidligere feilmelding. Ved feil registrerer konsumenten `lagring_ok = false` og en feilbeskrivelse
i en egen transaksjon, etter rollback av vedtaksendringene. En vellykket gjenlevering
setter statusen til `true` og fjerner feilmeldingen.
Feilbeskrivelsen inneholder en fast tekst og eventuelt SQLSTATE, ikke rå feilmeldinger som kan inneholde personopplysninger.

Hvis også registrering av feilstatus feiler, logges dette og den opprinnelige feilen kastes videre
med registreringsfeilen som en undertrykt feil. Da får JMS-mottaket rollback, og historikken
beholder forrige registrerte resultat. Hvis bevislagring aldri lykkes, finnes det ingen ny rad å oppdatere.
Statusen gjelder databaselagringen, ikke JMS-commit eller flytting til BOQ.

Konsumenten gjør ett behandlingsforsøk per JMS-levering. Alle behandlingsfeil kastes videre
til `DefaultMQ`, som gjør rollback av JMS-transaksjonen. Dette gjelder også ugyldig JSON,
manglende trekkdata, valideringsfeil og SQL-datafeil. En startet vedtakstransaksjon får rollback
før feilen kastes videre. Bevis og registrert feilstatus består i sine egne transaksjoner.
Feil ved lesing av meldingsinnhold eller manglende JMS-meldings-ID stopper behandlingen før beviset lagres.

Appen har ingen lokale retry-forsøk, ventetid eller egen BOQ-produsent.
MQ-oppsettet på inngangskøen styrer gjenlevering og flytting til BOQ gjennom `BOTHRESH` og `BOQNAME`.
Inngangskøens backout-terskel og en tilgjengelig BOQ må være konfigurert i MQ.
IBM MQ JMS-providerens backout-håndtering flytter meldingene; appen setter ikke disse køattributtene.
Ved ny levering gjenbrukes beviset med samme JMS-meldings-ID.

Feiltelleren `beregningsplattform_trekk_trekk_mq_listener_feilet_total` teller feilede
behandlingsforsøk, også ved gjenlevering. Den erstatter den tidligere telleren med suffikset `_boq_total`.

Databasetransaksjonene og JMS-transaksjonen er separate. Hvis vedtaket er lagret, men MQ-commit
feiler, kan samme melding bli behandlet igjen. Gjentatt behandling av samme tilstand dupliserer
ikke vedtak, perioder eller fagområder, men oppdaterer `mottatt`.
Et bevis som allerede er koblet til et vedtak, kan ikke kobles til et annet vedtak.

## Validering og normalisering

[TrekkValidering](../apps/trekk/src/main/kotlin/apps/trekk/TrekkValidering.kt)
validerer og normaliserer meldingen før tjenesten starter vedtakstransaksjonen.
Det gjelder også perioder og fagområder som er markert som feilregistrerte.

| Felt | Regel |
|---|---|
| `trekkvedtakId` | Må være oppgitt. |
| `kodeTrekktype`, `debitorId`, `brukerId` | Kan ikke være tomme eller bare inneholde blanktegn. |
| `kodeTrekkAlternativ` | Må ha fire tegn. De tre første kan ikke bare være blanktegn. Siste tegn angir satstype: `D`, `M` eller `P`. |
| `trekkstatus` | Må være `AVSL`, `FULL`, `HVIL`, `KANS` eller `LOPE`. Manglende verdi blir `LOPE`. |
| `belopSaldo` og periodenes `sats` | Kan ha høyst to desimaler utenom avsluttende nuller. Verdiene normaliseres til to desimaler. Saldo kan være `null`, men sats kan ikke være `null`. |
| Periodedatoer | Sluttdato kan mangle eller være lik startdatoen, men kan ikke være før startdatoen. Startdato må være unik innenfor meldingen. |
| `feilRegPeriode`, `feilRegFagomraade` | Må være `J` eller `N`. |
| `brukerIdPeriode` og `kodeFagomraade` | Kan ikke være tomme eller bare inneholde blanktegn. Fagområdekoder må være unike innenfor meldingen. |

Valideringen godtar små bokstaver i status, satstype og feilregistreringsflagg og gjør dem om
til store bokstaver. Den godtar tomme lister med perioder og fagområder.
Duplikatkontrollen gjelder alle rader, også J-markerte rader.
Hvis `sats` utelates fra JSON, bruker periodemodellen standardverdien `0.00`.
En eksplisitt `null`-verdi avvises.

## Opprettelse og oppdatering

[TrekkvedtakEndringsplanlegger](../apps/trekk/src/main/kotlin/apps/trekk/TrekkvedtakEndringsplanlegger.kt)
lager planen både ved opprettelse og oppdatering. `TrekkService` bruker de samme metodene
for å lagre perioder og fagområder i begge tilfeller.
Ved opprettelse inneholder planen bare nye rader, uten J-markerte rader.

```mermaid
flowchart TD
    A["Validert Trekk"] --> B{"Finnes trekkvedtaket?"}
    B -->|Nei| C["Lagre nytt trekkvedtak"]
    C --> J["Lag endringsplan og lagre perioder og fagområder"]
    B -->|Ja| D["Lag endringsplan"]
    D --> E["Oppdater trekkvedtak og synkroniser perioder og fagområder"]
    E --> F{"Kvalifisert for reberegning?"}
    F -->|Ja| G["Oppdater tidspkt_reberegn_kvalifisert"]
    F -->|Nei| H["Knytt bevis til trekkvedtak"]
    G --> H
    J --> H
    H --> I["Commit"]
```

## Protokoll mellom Oppdrag Z og trekk-komponenten

Oppdrag Z sender først en batch med alle aktive trekkvedtak med tilhørende gyldige perioder og fagområdetilordninger.
Dette utgjør alle rader fra relevante tabeller som har `lopenr = 9999`.
Deretter sender Oppdrag Z hele den gjeldende tilstanden hver gang det behandler en endring på trekkvedtaket.
Oppdrag Z sender bare informasjon fra tabellrader med `lopenr = 9999`, men raden kan også ha
`feilreg = "J"`. Det betyr at verdien ikke lenger skal tas hensyn til.

Meldingen er et øyeblikksbilde, ikke en liste over enkeltendringer.
Ved oppdatering identifiserer endringsplanen perioder med startdato og fagområder med kode.
Manglende rader fjernes. Perioder med `feilRegPeriode == "J"` fjernes også fra lagret tilstand og verken opprettes eller oppdateres.
Det samme gjelder fagområder med `feilRegFagomraade == "J"`.
Ved opprettelse av et nytt trekkvedtak lagres bare perioder med `feilRegPeriode == "N"`
og fagområder med `feilRegFagomraade == "N"`.

En periode med samme startdato oppdateres på eksisterende rad, også når sluttdatoen endres.
Endret startdato betyr at den gamle raden fjernes og en ny opprettes.
Tomme lister fjerner alle lagrede rader av den aktuelle typen.

Tjenesten bruker tilstanden som behandles sist. Den avviser ikke meldinger fordi `tidsPktReg`
er likt eller eldre enn det lagrede kildetidspunktet.

## Kvalifisering for reberegning

[ReberegnEvaluator](../apps/trekk/src/main/kotlin/apps/trekk/ReberegnEvaluator.kt)
sammenligner den tidligere lagrede tilstanden med den normaliserte meldingen,
uten J-markerte perioder og fagområder. Minst én av disse endringene kvalifiserer for reberegning:

| Funksjon | Endring som kvalifiserer |
|---|---|
| `erSaldoEndret` | Endret saldo, inkludert overgang til eller fra manglende saldo. Ulik desimalskala alene teller ikke, for eksempel `200` og `200.00`. |
| `erGyldigTomEndret` | Endret gyldighetsdato, inkludert overgang til eller fra åpen gyldighet. |
| `erTrekkstatusEndret` | Endret trekkvedtaksstatus. |
| `erTrekkperiodeEndret` | Nye eller fjernede perioder, endrede start- eller sluttdatoer, sats eller satstype. Ulik desimalskala på sats alene teller ikke. |
| `erFagomraaderEndret` | Endret sett med fagområdekoder. |

Å markere en lagret periode eller et lagret fagområde med `J` teller som fjerning og kvalifiserer.
En ny J-markert rad som ikke finnes i lagret tilstand, kvalifiserer ikke.
Rekkefølgen på perioder og fagområder påvirker ikke vurderingen.

Andre metadata, som kreditorreferanse, bruker og registreringstidspunkt, lagres uten å kvalifisere
for reberegning. Endret satstype har bare betydning i denne vurderingen når det finnes perioder
å sammenligne.

Nye trekkvedtak får `tidspkt_reberegn_kvalifisert` ved opprettelse.
Ved oppdatering setter tjenesten tidspunktet på nytt bare hvis evaluatorens resultat er `true`.
Gjentatt behandling av samme tilstand beholder dermed kvalifiseringstidspunktet.

### Tidspunkter på trekkvedtaket

| Databasefelt | Betydning |
|---|---|
| `tidspkt_reg` | Kildetidspunktet `tidsPktReg` fra Oppdrag Z. Tjenesten tolker det i tidssonen `Europe/Oslo`. |
| `mottatt` | Databasens tidspunkt for siste opprettelse eller oppdatering, også ved gjentatt behandling. |
| `tidspkt_reberegn_kvalifisert` | Databasens tidspunkt for opprettelse eller siste oppdatering som kvalifiserte for reberegning. |

## Oppslag i gjeldende trekk

`hentTrekkForBruker` leser data i en skrivebeskyttet transaksjon.
HTTP-routen kjører serviceoppslaget med `withContext(Dispatchers.IO)`, slik at blokkerende
JDBC-kall ikke opptar tråden som håndterer HTTP-forespørselen. Servicemetoden er fortsatt synkron.
[API-et](../apps/trekk/src/main/kotlin/apps/trekk/api/TrekkApi.kt) tilbyr metoden via
`POST /api/v1/trekkvedtak`, med `fodselsnummer` og valgfri `fom` i JSON-kroppen
og krav om applikasjonsrollen `trekk-read`.
Fødselsnummeret må bestå av 11 sifre. Dette er en formatkontroll, ikke en kontroll av kontrollsifrene.

`fom` er en dato på formatet `YYYY-MM-DD`. HTTP-routen sender datoen videre til
`hentTrekkForBruker(fodselsnummer, fom)`.

| `fom` | Filtrering |
|---|---|
| Oppgitt dato | Vedtakets `gyldig_tom` må være lik eller etter datoen, eller være `NULL`. Periodenes `dato_fom` må være lik eller før datoen, og `dato_tom` må være lik eller etter datoen, eller være `NULL`. |
| Utelatt eller `null` | Ingen datofiltrering på vedtak eller perioder. Både historiske og fremtidige perioder følger med. |

[TrekkvedtakRepository](../apps/trekk/src/main/kotlin/apps/trekk/repository/TrekkvedtakRepository.kt)
legger bare til datofiltrene og binder datoparameteren når `fom` er oppgitt.

Oppslaget returnerer i begge tilfeller bare vedtak som tilhører den oppgitte debitoren,
har status `LOPE` og har minst én periode etter eventuell datofiltrering.
Vedtak uten perioder utelates. Alle lagrede fagområdetilordninger for vedtakene følger med.

Start- og sluttdatoer er inklusive. Selv om parameteren heter `fom`, er den en oppslagsdato,
ikke starten på et intervall: perioder som starter etter datoen, følger ikke med når datoen er oppgitt.
Hvis ingen vedtak oppfyller kravene, returnerer API-et en tom liste.

Responsen inneholder vedtakets ID, eksterne trekk-ID, trekktypekode, saldo, gyldighetsdato,
prioritetsdato, perioder og fagområder. Periodene inneholder startdato, sluttdato, sats og satstype,
mens fagområdene inneholder kode.

Feilsvar med status 400, 403, 415 eller 500 bruker `application/problem+json`
med feltene `title`, `status` og `detail`.

## Databasemodell

Modellen viser trekk-tabellene etter Flyway-migrasjonene V1–V5.
Radens tilstedeværelse angir gyldig tilstand. J/N-flagg lagres bare i råmeldingshistorikken,
ikke som egne kolonner i perioder og fagområdetilordninger.
Et bevis i `trekkvedtak_historikk` kan eksistere uten kobling til et trekkvedtak.

```mermaid
erDiagram
    trekkvedtak ||--o{ trekkperiode : har
    trekkvedtak ||--o{ trekk_i_fagomraade : har
    trekkvedtak |o--o{ trekkvedtak_historikk : dokumenteres_av

    trekkvedtak {
        BIGINT id PK
        BIGINT ekstern_trekk_id UK
        TEXT trekktype
        TEXT trekkalternativ
        TEXT kreditor_tss_id
        TEXT kreditor_trekk_id
        TEXT kreditor_ref
        NUMERIC belop_saldo
        TEXT kreditor_kid
        DATE gyldig_tom
        TEXT ansv_enhet
        TEXT debitor_id
        DATE dato_pri_fom
        TEXT kilde
        TEXT trekkstatus
        TEXT bruker
        TIMESTAMPTZ tidspkt_reg
        TIMESTAMPTZ mottatt
        TIMESTAMPTZ tidspkt_reberegn_kvalifisert
    }

    trekkperiode {
        BIGINT id PK
        BIGINT trekkvedtak_id FK
        DATE dato_fom
        DATE dato_tom
        NUMERIC sats
        TEXT satstype
        TEXT bruker
        TIMESTAMPTZ tidspkt_reg
    }

    trekk_i_fagomraade {
        BIGINT id PK
        BIGINT trekkvedtak_id FK
        TEXT fagomraade_kode
        TIMESTAMPTZ tidspkt_reg
    }

    trekkvedtak_historikk {
        BIGINT id PK
        TEXT trekkvedtak "Råmelding"
        TIMESTAMPTZ tidspkt_reg
        TEXT jms_melding_id UK "Valgfri"
        BIGINT trekkvedtak_id FK "Valgfri"
        BOOLEAN lagring_ok "Valgfri"
        TEXT feilmelding "Valgfri"
    }
```

Perioder er unike per `(trekkvedtak_id, dato_fom)`, og fagområdetilordninger
per `(trekkvedtak_id, fagomraade_kode)`. `dato_tom` kan være tom, men kan ikke
være før `dato_fom`. `satstype` må være `D`, `M` eller `P`.
