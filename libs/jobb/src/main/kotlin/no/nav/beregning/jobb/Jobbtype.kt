package no.nav.beregning.jobb

import java.time.Duration

import org.jdbi.v3.core.Handle

import no.nav.beregning.jobb.cron.CronExpression

/**
 * Et steg motoren kjører for en jobb.
 */
fun interface Jobb {
    /**
     * Motoren committer databaseskriving på [transaksjon] sammen med jobbens ferdigstatus.
     * Jobben eier ikke transaksjonen og skal ikke committe, rulle tilbake eller lukke den.
     */
    fun utfor(
        input: Jobbinput,
        transaksjon: Handle,
    )
}

/**
 * Deklarasjonen av en jobbtype: hvordan den konstrueres og dens policy for retry/prioritet/cron.
 * Motor: `Jobbtype`.
 */
interface Jobbtype {
    val type: String
    val navn: String
    val beskrivelse: String

    /** Antall ganger jobben prøves før den settes til FEILET permanent. */
    val retries: Int get() = 3

    /** Standardprioritet for typen. Kan overstyres per [Jobbinput]. */
    val prioritet: Int get() = Prioritet.NORMAL

    /** Backoff mellom forsøk ved feil. */
    val retryBackoff: Duration get() = Duration.ofMinutes(5)

    /** Ved fullføring reskedulerer jobben seg selv etter dette mønsteret. */
    val cron: CronExpression? get() = null

    fun konstruer(): Jobb
}
