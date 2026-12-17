# Utsending av skattekortbestillinger

Ved aksept av et oppdrag registreres manglende bestillinger i `skattekort.bestilling` i samme transaksjon som oppdraget. En oppdragslytter signaliserer utsending etter commit. Signalet inneholder ingen personopplysninger og registrerer ikke en ny bestilling.

Dev-applikasjonen bruker `libs:task` til å kjøre utsenderen. Samtidige signaler slås sammen, og en cron-jobb sjekker køen hvert tiende minutt uavhengig av signalene. Jobbene kjører uten en åpen jobbtransaksjon rundt HTTP-kallet. Utsenderen reserverer og kvitterer hver bestilling i korte, separate transaksjoner.

Utsenderen behandler maks 100 bestillinger per tømming og starter ikke flere forsøk etter at tidsbudsjettet på ti sekunder er brukt opp. Mislykkede bestillinger får økende ventetid før neste forsøk. Resilience4j pauser utsending ved gjentatte avhengighetsfeil. Utsendingen kan gjentas ved krasj etter et vellykket HTTP-kall.

Utsending er av som standard. Sett `SKATTEKORT_UTSENDING_AKTIVERT=true` for å aktivere den i dev. Jobbkøen migreres i skjemaet `task` når utsending er aktivert. Produksjon starter ikke utsenderen eller jobbmotoren.
