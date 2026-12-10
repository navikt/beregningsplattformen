package no.nav.utbetaling.beregning.oppdragsmottak.intern

import libs.jdbc.Transactions
import libs.oppdrag.Oppdrag

internal class DatabaseLytter(
    private val transactions: Transactions,
) : InternOppdragslytter {
    override suspend fun nyttOppdrag(
        innsending: Innsending,
        oppdrag: Oppdrag,
    ) {
        transactions.transaction {
            val id = OppdragsmottakRepository.lagreBevis(innsending)
            val oppdrag = Oppdrag.fraXml(innsending.xml)

            when (oppdrag) {
                is Oppdrag.Simulering -> OppdragsmottakRepository.lagreFeil("Kan ikke motta simulering via MQ", id)
                is Oppdrag.UgyldigKombinasjon -> OppdragsmottakRepository.lagreFeil("${oppdrag.feil.message}", id)
                is Oppdrag.UgyldigOppdrag -> OppdragsmottakRepository.lagreFeil("${oppdrag.feil.message}", id)
                is Oppdrag.Utbetaling -> {
                    val (fagområde, fagsystemId) =
                        oppdrag.oppdragstidslinje.first().second.values.first().let {
                            it.fagområde to it.fagsystemId
                        }
                    OppdragsmottakRepository.lagreAkseptert(fagomraade = fagområde, fagsystemId = fagsystemId, bevistabellId = id)
                }
            }
        }
    }
}
