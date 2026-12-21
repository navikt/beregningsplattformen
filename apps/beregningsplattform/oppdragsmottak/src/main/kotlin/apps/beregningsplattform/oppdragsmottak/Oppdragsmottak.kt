package apps.beregningsplattform.oppdragsmottak

import java.time.Instant
import java.time.Year

import apps.beregningsplattform.oppdragsmottak.intern.MetricsLytter
import apps.beregningsplattform.oppdragsmottak.intern.OppdragXmlConsumer
import apps.beregningsplattform.oppdragsmottak.intern.OppdragsmottakRepository
import apps.beregningsplattform.oppdragsmottak.intern.UgyldigOppdragLoggeLytter
import apps.beregningsplattform.oppdragsmottak.intern.opprettOppdragslagrer
import apps.beregningsplattform.oppdragsmottak.intern.somIntern
import io.micrometer.core.instrument.MeterRegistry
import libs.beregningcontext.BeregningContext
import libs.domene.identifikator.Personidentifikator
import libs.log.open
import libs.oppdrag.Oppdrag
import libs.oppdrag.OppdragId
import libs.oppdrag.Oppdragstidslinje
import org.jdbi.v3.core.Handle

class Oppdragsmottak(
    meterRegistry: MeterRegistry,
    config: Map<String, String> = System.getenv(),
    oppdragslyttere: List<Oppdragslytter> = emptyList(),
    private val transaction: ((Handle.() -> Unit) -> Unit)?,
    bestillSkattekort: ((Handle, Personidentifikator, Year) -> Unit)?,
    migrate: ((schema: String, location: String) -> Unit)?,

    val beregningContext: () -> BeregningContext
) {
    init {
        migrate?.let {
            open.info("Kjører migreringer for oppdragsmottak")
            it("oppdragsmottak", "classpath:db/migration/oppdragmottak")
            open.info("Migreringer for oppdragsmottak er fullført")
        }
    }

    private val interneOppdragslyttere =
        listOfNotNull(
            MetricsLytter(meterRegistry),
            UgyldigOppdragLoggeLytter,
        ) + oppdragslyttere.map(Oppdragslytter::somIntern)

    private val oppdragXmlConsumer =
        OppdragXmlConsumer(
            config = config,
            oppdragslagrer = opprettOppdragslagrer(transaction, bestillSkattekort),
            oppdragslyttere = interneOppdragslyttere,
            nyBeregningContext = beregningContext
        )

    fun hentOppdragstidslinje(
        oppdragId: Set<OppdragId>,
        beregningstidspunkt: Instant,
    ): Oppdragstidslinje {
        val transaction = transaction ?: return Oppdragstidslinje()
        val payloads = mutableListOf<String>()
        transaction {
            payloads.addAll(OppdragsmottakRepository.finnOppdrag(this, oppdragId, beregningstidspunkt))
        }
        val oppdrag = Oppdrag.fraXml(*payloads.toTypedArray())
        return when (oppdrag) {
            is Oppdrag.Simulering -> throw IllegalStateException("Simulering ikke akseptert her")
            is Oppdrag.UgyldigKombinasjon -> throw IllegalStateException("Feil i oppdrag ${oppdrag.feil.message}")
            is Oppdrag.UgyldigOppdrag -> throw IllegalStateException("Ugyldig oppdrag ${oppdrag.feil.message}")
            is Oppdrag.Utbetaling -> oppdrag.oppdragstidslinje
        }
    }

    fun start() {
        oppdragXmlConsumer.start()
    }

    fun stop() {
        oppdragXmlConsumer.close()
    }
}
