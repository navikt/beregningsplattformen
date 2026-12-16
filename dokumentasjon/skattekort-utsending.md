# Drift av skattekortutsending i dev

Utsendingen leser eksisterende rader i `skattekort.bestilling`. Lytteren
oppretter ikke bestillinger. `2xx` betyr at bestillingen er sendt, ikke at
skattekortet er mottatt. Et ukjent utfall kan føre til en ny sending.

## Hva utløser utsendingen?

```text
Oppdragsmottak → Oppdragslytter → signal → engangsoppgave ─┐
                                                           ├→ SkattekortUtsender → sokos-skattekort
DbScheduler → periodisk oppgave   ─────────────────────────┘
```

- **Ved mottak av oppdrag:** Etter at Oppdragsmottak har lagret oppdraget,
  signaliserer `Oppdragslytter` til `SkattekortPlanlegging` ved hvert kall,
  uavhengig av oppdragets innhold. Lytteren gjør ingen database- eller
  HTTP-kall. I bakgrunnen ber signalet DbScheduler om en engangsoppgave
  som kan kjøres med en gang. Flere signaler kan samles i én oppgave.
- **Periodisk:** Neste periodiske tømming er klar ti minutter etter at den
  forrige er ferdig. DbScheduler sjekker fortsatt sin egen oppgavetabell
  hvert sekund, ikke bestillingstabellen. Den periodiske oppgaven fanger opp utsatte bestillinger og
  bestillinger som ikke ble plukket opp av et signal, for eksempel hvis
  signalet kom under en pågående tømming.

Begge oppgavene bruker samme utsender. Den plukker maksimalt 100
bestillinger per kjøring og starter ikke et nytt plukk etter 10 sekunder.
Et sendeforsøk som allerede er startet har en egen frist på 30 sekunder.
Utsenderen lagrer leasen før HTTP-kallet og kvitterer eller utsetter
bestillingen i en egen transaksjon etterpå. Er køen tom eller bryteren åpen,
sender den ingenting.

Flyway oppretter `scheduler.scheduled_tasks` ved vanlig databaseoppstart,
også når utsending er av. Tabellen inneholder oppgaver, ikke bestillinger
eller personopplysninger. Bestillingene blir liggende i
`skattekort.bestilling`. `DevApplication` oppretter, starter og stopper
DbScheduler selv. Den starter etter Flyway, bare når utsending er aktivert
i dev. Prod bruker ikke denne
databaseoppstarten og kjører verken migreringen eller DbScheduler.
Ved nedstenging avbryter applikasjonen utsendingen og stopper planleggeren
før datakildene lukkes. `SkattekortMottak` håndterer REST-rutene og eier
ikke planleggeren.

## Før aktivering

1. Bekreft at `sokos-skattekort` i Q2 gir
   `beregningsplattform/beregningsplattformen-beregningsplattform`
   `bestille-role`. Behold Entra-scope
   `api://dev-gcp.okonomi.sokos-skattekort/.default`.
2. Bekreft at Q2 har registrert `BEREGNINGSPLATTFORMEN_BEREGNINGSPLATTFORM`
   som `forsystem`, og at svar rutes tilbake til Beregningsplattformen.
   Ikke bruk `DARE_POC` som reserveverdi.
3. Klargjør [køvarselet](#køvarsel) for `dev-gcp` før aktivering. Det er
   forventet at varseluttrykket ikke får måledata mens utsendingen er av.
4. La `SKATTEKORT_UTSENDING_AKTIVERT` være unset eller `false` til
   tilgangen og rutingen er bekreftet og varselet er klargjort. Ved en
   senere, godkjent aktivering settes flagget til `true` kun i `dev-gcp`.

Denne endringen aktiverer ikke utsending og skal ikke deployes som del av
implementeringen.

## Køvarsel

Sett opp et dev-varsel når eldste usendte rad er over 30 minutter gammel:

```promql
max(skattekort_utsending_ko_eldste_seconds{
  namespace="beregningsplattform",
  app="beregningsplattformen-beregningsplattform"
}) > 1800
```

Avgrens regelen til `dev-gcp`. Replikaene måler samme kø, så bruk `max`,
ikke `sum`.

## Verifisering etter aktivering

Når måledata er tilgjengelige i Prometheus, verifiser at varselregelen
evaluerer mot dev-serien, og at varselet utløses når eldste usendte rad
passerer 30 minutter. Kontroller også at en syntetisk bestilling får `2xx`
og `sendt_tidspunkt`, og at svaret rutes riktig.

Kødybde (`skattekort_utsending_ko_antall`) og alder leses fra
databasen hvert 30. sekund etter forrige måling, ikke ved Prometheus-skrap.
`NaN` betyr at køstatus ikke kunne leses eller ikke er målt ennå; se da på
`skattekort_utsending_databasefeil_total` med `operasjon="køstatus"`.

Ved varsel, sjekk `skattekort_utsending_forsok_total` per `utfall`,
`skattekort_utsending_bryter_apnet_total` per feilutfall og Resilience4j-metrikken
`resilience4j_circuitbreaker_state{name="skattekort-utsending"}` per replika.
Aktiv tilstand (`closed`, `open` eller `half_open`) har verdien 1. Bryteren kan
gå til `half_open` ved første plukkforsøk etter pausen, også når køen er tom.
`resilience4j_circuitbreaker_not_permitted_calls_total{name="skattekort-utsending"}`
teller nektede plukkforsøk, ikke bestillinger som ble hoppet over.

`skattekort_utsending_http_omforsok_total` teller interne omforsøk som Ktor
beslutter for både tokenkall og bestillingskall. Telleren har ingen etiketter
og økes før ventetiden, så også et omforsøk som avbrytes under ventingen
telles. Disse omforsøkene logges ikke og gir ikke egne sendeforsøk i køen
eller egne vurderinger i bryteren.

Ved tilbakerulling settes flagget til `false`. Behold migreringene og alle
usendte rader. En avbrutt bestilling uten kvittering kan plukkes på nytt
etter at leasen utløper.

## Lokal integrasjonstest

Testcontainers starter en disponibel PostgreSQL-database. Testene kjører
Flyway og legger inn syntetiske bestillinger.

```sh
./gradlew :apps:beregningsplattform:skattekort:test --tests '*SkattekortUtsendingOppstartTest' \
  :apps:beregningsplattform:test --tests '*SkattekortPlanleggingTest'
```
