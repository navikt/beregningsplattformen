# Målbilde T1 2027 – mottak og sammenligning (utkast til diskusjon)

**Bærende prinsipp:** Først samles grunnlaget inn, og hver melding lagres i sin egen
transaksjon (inbox). Selve beregningen leser bare lokale data og gjør **ingen eksterne kall**.
Alt som skal ut av plattformen, legges i en outbox i samme transaksjon som endringen og sendes
etterpå. Ingen databasetransaksjon holdes åpen mens vi venter på et eksternt system. Outbox-jobben
reserverer raden i én kort transaksjon, kaller det eksterne systemet uten transaksjon og
avslutter raden i en ny kort transaksjon. Levering skjer minst én gang, så mottakeren må
tåle duplikater.

## 1. Mottak og bestilling

```mermaid
---
config:
  sequence:
    hideUnusedParticipants: true
---
sequenceDiagram
    autonumber
    participant helved as Helved (MQ)
    participant ozb as OppdragZ beregning (MQ)
    participant ozt as OppdragZ trekk (MQ)
    participant sk as sokos-skattekort
    box Trekk (egen app)
    participant trekk as trekk
    participant tdb as trekk-database
    end
    box Beregningsplattform
    participant om as Oppdragsmottak
    participant bm as StormaskinBeregningsmottak
    participant tm as Trekkvedtakmottak
    participant skm as Skattemottak
    participant ob as Outbox-jobb
    participant db as database
    end

    Note over helved,db: A. Oppdrag – én transaksjon per melding
    helved->>om: Oppdrag (XML)
    om->>db: TX: lagre bevis + akseptert/avvist<br/>+ outbox "bestill skattekort" (hvis skattepliktig)

    Note over helved,db: B. Bestilling av skattekort – utenfor transaksjon
    ob->>db: TX: reserver rad (status, frist)
    ob->>sk: Bestill skattekort (uten TX, idempotent)
    ob->>db: TX: marker sendt / nytt forsøk senere (+ alarm)

    Note over helved,db: C. Skattekort inn (hendelse eller tilbakekall – ikke avklart)
    sk->>skm: Nytt eller oppdatert skattekort
    skm->>db: TX: lagre skattekort (gyldighet + mottakstidspunkt)

    Note over helved,db: D. Trekkvedtak inn
    ozt->>trekk: Trekkvedtak
    trekk->>tdb: TX: lagre trekkvedtak (kilde) + outbox "trekkvedtak endret"
    trekk->>tm: Trekkvedtak endret (hendelse, f.eks. Kafka)
    tm->>db: TX: lagre lokal lesekopi (gyldighet + mottakstidspunkt, idempotent)

    Note over helved,db: E. Stormaskinberegning inn
    ozb->>bm: Stormaskinberegning (JSON)
    bm->>db: TX: lagre beregning (inbox) + opprett oppgave "sammenlign"
```

## 2. Sammenligning – ingen eksterne kall

```mermaid
---
config:
  sequence:
    hideUnusedParticipants: true
---
sequenceDiagram
    autonumber
    box Beregningsplattform
    participant oppg as Oppgavekjører
    participant cmp as Beregningssammenligner
    participant kb as Kontekstbygger
    participant mot as Beregningsmotor
    participant db as database
    end

    Note over oppg,db: Én transaksjon fra plukk til ferdig, bare lokale data
    oppg->>db: Plukk neste "sammenlign"-oppgave (SKIP LOCKED)
    oppg->>cmp: Sammenlign(stormaskinberegning-id)
    cmp->>kb: Bygg kontekst(fagområde, fagsystem-id, tidspunkt)
    Note over kb,db: Alt hentes slik det var kjent da OppdragZ beregnet (mottatt ≤ tidspunktet)
    kb->>db: Oppdrag
    kb->>db: Trekkvedtak gyldige for perioden
    kb->>db: Skattekort gyldig for perioden
    kb->>db: Relaterte (tidligere) beregninger
    alt Grunnlaget er komplett
        kb-->>cmp: Beregningsgrunnlag
        cmp->>mot: beregn(grunnlag)
        mot-->>cmp: Ny beregning
        cmp->>cmp: Sammenlign med stormaskinberegningen
        cmp->>db: Lagre resultat (likt / mismatch + diff), metrikk
        cmp->>db: Marker oppgave ferdig
    else Mangler skattekort eller trekk
        kb-->>cmp: Ufullstendig grunnlag
        cmp->>db: Marker "venter på grunnlag" (ny runde senere / egen metrikk)
    else Plattformen kan ikke beregne (ikke støttet)
        cmp->>db: Lagre "ikke støttet" – telles ikke som mismatch
    end
```
