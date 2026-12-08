# Trekk-komponenten

[TrekkService](../apps/trekk/src/main/kotlin/no/nav/utbetaling/beregning/trekk/TrekkService.kt)
lagrer trekkvedtak fra Oppdrag Z med perioder og fagområder. Trekkvedtaket opprettes eller oppdateres ut fra ekstern `trekkvedtakId`.

## Meldingsflyt og transaksjoner

`TrekkConsumer` lagrer råmeldingen som bevis før JSON dekodes.
`lagreTrekkvedtakBevis` bruker en egen transaksjon og returnerer bevis-IDen.
Samme JMS-meldingsID gir samme bevis-ID uten å overskrive råmeldingen.
Ved ny levering forsøkes behandlingen på nytt.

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

Feil i trekkvedtaksbehandlingen gir rollback av vedtaksendringer og beviskobling,
men det separat-lagrede beviset består. Konsumenten sender ugyldige meldinger
til feilkøen. Andre feil kastes videre slik at MQ-behandlingen kan forsøkes igjen.

## Opprettelse og oppdatering

Begge bruker `TrekkvedtakEndringsplanlegger` og de samme metodene for å lagre
perioder og fagområder. Ved opprettelse inneholder planen bare nye rader,
uten J-markerte rader.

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
Oppdrag Z sender initielt en batch med alle aktive trekkvedtak med tilhørende gyldige perioder og fagområdetilordninger. 
Dette utgjør alle rader fra relevante tabeller som har `lopenr = 9999`.
Etter den initielle lasten, vil Oppdrag Z sende trekkvedtakets gyldig nå-tilstand hver gang det behandler en endring på trekkvedtaket.
Oppdrag Z vil kun sende informasjon fra tabellrader med `lopenr = 9999`, men raden kan også ha en tilknyttet `feilreg = "J"` som betyr at verdien ikke lenger skal tas hensyn til.

Ved oppdatering identifiserer endringsplanen perioder med startdato og fagområder med kode. 
Manglende rader fjernes. Perioder med `feilRegPeriode == "J"` fjernes også fra lagret tilstand og hverken opprettes eller oppdateres. 
Det samme gjelder fagområder med `feilRegFagomraade == "J"`.
Ved opprettelse av et nytt trekkvedtak lagres bare perioder med `feilRegPeriode == "N"`
og fagområder med `feilRegFagomraade == "N"`.

`ReberegnEvaluator` reagerer på endringer i saldo, gyldighetsdato, trekkvedtaksstatus, periodedatoer, sats, satstype, feilregistrering og fagområder. 
Evaluatoren sammenligner lagret tilstand med mottatt tilstand uten J-markerte perioder og fagområder.
Fjerning av lagrede rader kvalifiserer for reberegning, men gjentatt mottak av samme tilstand gjør ikke det.
Andre metadata utløser ikke kvalifisering for reberegning av trekkvedtaket. Nye trekkvedtak får kvalifiseringstidspunkt ved opprettelse.
Tjenesten markerer et mulig behov for reberegning, men utfører ikke selve beregningen.

## Databasemodell

Modellen viser trekk-tabellene etter Flyway-migrasjonene V1–V4.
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
    }
```

Perioder er unike per `(trekkvedtak_id, dato_fom)`, og fagområdetilordninger
per `(trekkvedtak_id, fagomraade_kode)`. `dato_tom` kan være tom, men kan ikke
være før `dato_fom`. `satstype` må være `D`, `M` eller `P`.
