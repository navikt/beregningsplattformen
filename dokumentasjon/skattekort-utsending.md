# Drift av skattekortutsending i dev

Utsendingen leser eksisterende rader i `skattekort.bestilling`. Oppdragsmottak
er ikke koblet til bestillingsprodusenten på denne grenen og oppretter derfor
ikke nye rader automatisk. `2xx` betyr at bestillingen er sendt, ikke at
skattekortet er mottatt. Et ukjent utfall kan føre til en ny sending.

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
`skattekort_utsending_bryter_apnet_total` per feilutfall og
`skattekort_utsending_bryter_tilstand` per replika. En nektet plukkrunde
registreres i `skattekort_utsending_bryter_hoppet_over_total`; det betyr
ikke at en bestemt bestilling ble hoppet over.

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
./gradlew :apps:beregningsplattform:skattekort:test --tests '*SkattekortUtsendingOppstartTest'
```
