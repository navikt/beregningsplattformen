package no.nav.utbetaling.beregning.oppdragsmottak

import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage
import org.jdbi.v3.core.Jdbi

import no.nav.utbetaling.beregning.log.Log
import no.nav.utbetaling.beregning.log.secureLog
import no.nav.utbetaling.beregning.mq.DefaultMQ
import no.nav.utbetaling.beregning.mq.DefaultMQConsumer
import no.nav.utbetaling.beregning.mq.MQConfig
import no.nav.utbetaling.beregning.oppdrag.Oppdrag
import no.nav.utbetaling.beregning.oppdragsmottak.intern.OppdragsmottakRepository

internal class OppdragXmlConsumer(
    config: Map<String, String> = System.getenv(),
    private val oppdragslyttere: List<Oppdragslytter> = emptyList(),
    private val jdbi: Jdbi,
    private val brukDatabase: Boolean,
) : AutoCloseable {
    private fun Map<String, String>.configFor(key: String): String = requireNotNull(this[key]) { "Mangler config for $key" }

    private val mqConfig =
        MQConfig(
            host = config.configFor("OPPDRAGSMOTTAK_MQ_HOST"),
            port = config.configFor("OPPDRAGSMOTTAK_MQ_PORT").toInt(),
            channel = config.configFor("OPPDRAGSMOTTAK_MQ_CHANNEL"),
            manager = config.configFor("OPPDRAGSMOTTAK_MQ_MANAGER"),
            username = config.configFor("OPPDRAGSMOTTAK_MQ_USERNAME"),
            password = config.configFor("OPPDRAGSMOTTAK_MQ_PASSWORD"),
        )

    private val queueName = config.configFor("OPPDRAGSMOTTAK_MQ_QUEUE")
    private val consumer = DefaultMQConsumer(DefaultMQ(mqConfig), MQQueue(queueName), ::onMessage)

    fun start() {
        consumer.start()
        Log.info("Oppdragsmottak startet og lytter på kø: $queueName")
    }

    override fun close() {
        consumer.close()
        Log.info("Oppdragsmottak avsluttet lytting på kø: $queueName")
    }

    private fun onMessage(message: TextMessage) {
        if (brukDatabase) {
            lagreOppdrag(message)
        } else {
            val oppdrag = Oppdrag.fraXml(message.text)
            oppdragslyttere.forEach { it.nyttOppdrag(oppdrag) }
            secureLog.info("Received MQ message: {}", oppdrag.toString())
        }
    }

    private fun lagreOppdrag(message: TextMessage) {
        jdbi.inTransaction<_, Exception> { handle ->
            val id = OppdragsmottakRepository.lagreBevis(handle, message.text)
            val oppdrag = Oppdrag.fraXml(message.text)

            when (oppdrag) {
                is Oppdrag.Simulering -> OppdragsmottakRepository.lagreFeil(handle, "Kan ikke motta simulering via MQ", id)
                is Oppdrag.UgyldigKombinasjon -> OppdragsmottakRepository.lagreFeil(handle, " ${oppdrag.feil.message}", id)
                is Oppdrag.UgyldigOppdrag -> OppdragsmottakRepository.lagreFeil(handle, " ${oppdrag.feil.message}", id)
                is Oppdrag.Utbetaling -> {
                    val (fagområde, fagsystemId) =
                        oppdrag.oppdragstidslinje.first().second.values.first().let {
                            it.fagområde to it.fagsystemId
                        }
                    OppdragsmottakRepository.lagreAkseptert(handle, fagomraade = fagområde, fagsystemId = fagsystemId, bevistabellId = id)
                }
            }
        }
    }
}
