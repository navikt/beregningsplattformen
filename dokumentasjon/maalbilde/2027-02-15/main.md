# Mottak og sammenligning beregning

```mermaid
---
config:
  sequence:
    hideUnusedParticipants: true
---
sequenceDiagram
    autonumber
    participant oz-MQ-beregning@{ "type" : "queue" }
    participant oz-MQ-trekk@{ "type": "queue" }
    participant hel-ved-mq@{ "type": "queue" }
    participant sokos-skattekort@{ "type" : "boundary" }
    participant trekkvedtak
    participant trekkvedtak-database@{ "type" : "database" }
    box Beregningsplattform

    participant StormaskinBeregningsmottak
    participant beregningssammenligner
    participant Beregning
    participant Skattemottak
    participant Oppdragsmottak
    participant trekkvedtakmottak
    participant database@{ "type" : "database" }
    end
    
    oz-MQ-beregning->>StormaskinBeregningsmottak: Beregning
    StormaskinBeregningsmottak->>database: Lagre beregning
    activate beregningssammenligner
    StormaskinBeregningsmottak->>beregningssammenligner: Beregning
    activate Beregning
    beregningssammenligner<<->>Beregning: Lag beregning(oppdragid, periode)
    Beregning<<->>Oppdragsmottak: Hent oppdrag fra DB
    activate Skattemottak
    Beregning->>Skattemottak: Hent skattekort fra DB
    alt Skattekort eksisterer lokalt
    Skattemottak<<->>database: Hent lokalt skattekort
    else Skattekort eksisterer i sokos-skattekort
    Skattemottak<<->>database: Lokalt skattekort finnes ikke
    Skattemottak->>sokos-skattekort: Be om skattekort
    sokos-skattekort->>Skattemottak: Returner skattekort
    note over sokos-skattekort,Skattemottak: Krever endring i sokos-skattekort
    else Skattekort eksisterer ikke i sokos-skattekort
    Skattemottak<<->>database: Lokalt skattekort finnes ikke
    Skattemottak->>sokos-skattekort: Be om skattekort
    sokos-skattekort->>Skattemottak: Forespørsel registrert, intet skattekort
    note over sokos-skattekort,Skattemottak: Dette bør ikke kunne skje om vi gjør endringen i sokos-skattekort? Racecondition?
    end
    Skattemottak->>Beregning:
    deactivate Skattemottak
    activate trekkvedtakmottak
    Beregning->>trekkvedtakmottak: Hent trekkvedtak
    trekkvedtakmottak->>trekkvedtak: REST-kall
    trekkvedtak->>trekkvedtak-database:
    trekkvedtak-database->>trekkvedtak:
    trekkvedtak->>trekkvedtakmottak:
    trekkvedtakmottak->>beregningssammenligner:
    deactivate trekkvedtakmottak
    Beregning<<->>StormaskinBeregningsmottak: Hent relaterte beregninger
    Beregning->>beregningssammenligner: Lokal beregning
    deactivate Beregning
    beregningssammenligner->database: Lagre sammenligning
    deactivate beregningssammenligner
```

# Mottak oppdrag

```mermaid
---
config:
  sequence:
    hideUnusedParticipants: true
---
sequenceDiagram
    autonumber
    participant oz-MQ-beregning@{ "type" : "queue" }
    participant oz-MQ-trekk@{ "type": "queue" }
    participant hel-ved-mq@{ "type": "queue" }
    participant sokos-skattekort@{ "type" : "boundary" }
    participant trekkvedtak
    participant trekkvedtak-database@{ "type" : "database" }
    box Beregningsplattform

    participant StormaskinBeregningsmottak
    participant beregningssammenligner
    participant Beregning
    participant Skattemottak
    participant Oppdragsmottak
    participant trekkvedtakmottak
    participant database@{ "type" : "database" }
    end
    
    hel-ved-mq->>Oppdragsmottak: Oppdrag
    Oppdragsmottak->>database: Oppdrag
    
```

# Motta trekkvedtak

```mermaid
---
config:
  sequence:
    hideUnusedParticipants: true
---
sequenceDiagram
    autonumber
    participant oz-MQ-beregning@{ "type" : "queue" }
    participant oz-MQ-trekk@{ "type": "queue" }
    participant hel-ved-mq@{ "type": "queue" }
    participant sokos-skattekort@{ "type" : "boundary" }
    participant trekkvedtak
    participant trekkvedtak-database@{ "type" : "database" }
    box Beregningsplattform

    participant StormaskinBeregningsmottak
    participant beregningssammenligner
    participant Beregning
    participant Skattemottak
    participant Oppdragsmottak
    participant trekkvedtakmottak
    participant database@{ "type" : "database" }
    end
    
    oz-MQ-trekk->>trekkvedtak: Trekkvedtak
    trekkvedtak->>trekkvedtak-database: Trekkvedtak    
```

# Motta skattekort

```mermaid
---
config:
  sequence:
    hideUnusedParticipants: true
---
sequenceDiagram
    autonumber
    participant oz-MQ-beregning@{ "type" : "queue" }
    participant oz-MQ-trekk@{ "type": "queue" }
    participant hel-ved-mq@{ "type": "queue" }
    participant sokos-skattekort@{ "type" : "boundary" }
    participant trekkvedtak
    participant trekkvedtak-database@{ "type" : "database" }
    box Beregningsplattform

    participant StormaskinBeregningsmottak
    participant beregningssammenligner
    participant Beregning
    participant Skattemottak
    participant Oppdragsmottak
    participant trekkvedtakmottak
    participant database@{ "type" : "database" }
    end
    
    sokos-skattekort->>Skattemottak: Nytt eller oppdatert skattekort
    Skattemottak->>database:
```
