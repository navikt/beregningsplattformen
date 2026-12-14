package apps.beregningsplattform.oppdragsmottak.intern

import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId

import domene.identifikator.Personidentifikator
import libs.oppdrag.Oppdrag
import org.jdbi.v3.core.Handle

private val OSLO = ZoneId.of("Europe/Oslo")

internal interface Oppdragslagrer {
    fun lagreBevis(innsending: Innsending): Long

    fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    )
}

internal class DatabaseOppdragslagrer(
    private val transaction: (Handle.() -> Unit) -> Unit,
    private val bestillSkattekort: (Handle, Personidentifikator, Year) -> Unit,
) : Oppdragslagrer {
    override fun lagreBevis(innsending: Innsending): Long {
        var bevisId: Long? = null // TODO: Vi må fikse slik at transaction kan returnere verdier.
        transaction {
            bevisId = OppdragsmottakRepository.lagreBevis(this, innsending)
        }
        return checkNotNull(bevisId)
    }

    override fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    ) {
        transaction {
            when (oppdrag) {
                is Oppdrag.Simulering -> OppdragsmottakRepository.lagreFeil(this, "Kan ikke motta simulering via MQ", bevisId)
                is Oppdrag.UgyldigKombinasjon -> OppdragsmottakRepository.lagreFeil(this, "${oppdrag.feil.message}", bevisId)
                is Oppdrag.UgyldigOppdrag -> OppdragsmottakRepository.lagreFeil(this, "${oppdrag.feil.message}", bevisId)
                is Oppdrag.Utbetaling -> {
                    val (fagområde, fagsystemId) =
                        oppdrag.oppdragstidslinje.first().second.values.first().let {
                            it.fagområde to it.fagsystemId
                        }
                    OppdragsmottakRepository.lagreAkseptert(this, fagomraade = fagområde, fagsystemId = fagsystemId, bevistabellId = bevisId)
                    val innevaerendeAar = Year.of(LocalDate.ofInstant(Instant.now(), OSLO).year)
                    finnSkattekortbehov(oppdrag.oppdragstidslinje, innevaerendeAar).forEach { (fnr, aar) ->
                        bestillSkattekort(this, fnr, aar)
                    }
                }
            }
        }
    }
}

internal fun opprettOppdragslagrer(
    transaction: ((Handle.() -> Unit) -> Unit)?,
    bestillSkattekort: ((Handle, Personidentifikator, Year) -> Unit)?,
): Oppdragslagrer {
    if (transaction == null) {
        require(bestillSkattekort == null) { "Skattekortbestilling kan ikke kobles til uten database" }
        return NoopOppdragslagrer
    }
    return DatabaseOppdragslagrer(
        transaction,
        requireNotNull(bestillSkattekort) { "Oppdragsmottak med database krever skattekortbestilling" },
    )
}

internal object NoopOppdragslagrer : Oppdragslagrer {
    override fun lagreBevis(innsending: Innsending): Long = 0L

    override fun lagreOppdrag(
        bevisId: Long,
        oppdrag: Oppdrag,
    ) {
        // noop
    }
}
