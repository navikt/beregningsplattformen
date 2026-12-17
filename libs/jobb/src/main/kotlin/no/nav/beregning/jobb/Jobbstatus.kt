package no.nav.beregning.jobb

/**
 * Livssyklus for en jobb. Samme verdier som motors `Jobbstatus`.
 *
 * KLAR    - lagt i kø, venter på å bli plukket
 * PLUKKET - en worker har tatt jobben og kjører den nå
 * FERDIG  - utført uten feil, kan arkiveres
 * FEILET  - utføreren kastet; venter på nytt forsøk eller manuell håndtering
 * AVBRUTT - stoppet manuelt, skal ikke plukkes på nytt
 */
enum class Jobbstatus {
    KLAR,
    PLUKKET,
    FERDIG,
    FEILET,
    AVBRUTT,
}
