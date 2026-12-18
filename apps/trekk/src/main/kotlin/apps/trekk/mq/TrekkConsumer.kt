package apps.trekk.mq

import java.sql.SQLException

import kotlinx.serialization.SerializationException

import apps.trekk.Metrics
import apps.trekk.TrekkService
import apps.trekk.dto.TrekkDTO
import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.TextMessage
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.log.sensitive
import libs.mq.DefaultMQConsumer
import libs.mq.MQ

class TrekkConsumer(
    private val trekkService: TrekkService,
    mq: MQ,
    listenerQueue: MQQueue,
) : AutoCloseable {
    private val consumer = DefaultMQConsumer(mq, listenerQueue, open, ::onMessage)

    fun start() {
        consumer.start()
    }

    override fun close() {
        consumer.close()
    }

    private fun onMessage(message: TextMessage) {
        var meldingsId: String? = null
        var trekkBevisId: Long? = null
        try {
            val jmsMessage = message.getBody(String::class.java)
            meldingsId = checkNotNull(message.jmsMessageID) { "JMS-meldingen mangler meldings-ID" }
            sensitive.info("Mottatt trekkvedtak fra OppdragZ: $jmsMessage")
            val bevisId = trekkService.lagreTrekkvedtakBevis(jmsMessage, meldingsId)
            trekkBevisId = bevisId
            val trekkWrapper = KotlinxJson.decodeFromString<TrekkDTO>(jmsMessage)
            val trekk = trekkWrapper.trekk ?: throw IllegalArgumentException("Trekkdata mangler i meldingen")
            trekkService.lagEllerOppdaterTrekkvedtak(trekk, bevisId)
        } catch (exception: Exception) {
            Metrics.trekkFeiletCounter.inc()
            open.error("Prosessering av trekkmeldingen ${meldingsId ?: "ukjent"} feilet")
            sensitive.error("Prosessering av trekkmeldingen ${meldingsId ?: "ukjent"} feilet", exception)
            trekkBevisId?.let { registrerFeil(it, exception) }
            throw exception
        }
        Metrics.trekkOkCounter.inc()
    }

    private fun registrerFeil(
        trekkBevisId: Long,
        exception: Exception,
    ) {
        val feilmelding =
            when (exception) {
                is SerializationException -> "Ugyldig JSON eller ugyldig meldingsformat."
                is IllegalArgumentException -> "Trekkdata mangler eller er ugyldige."
                is SQLException -> {
                    val sqlState = exception.sqlState?.takeIf { it.matches(Regex("[0-9A-Z]{5}")) }
                    if (sqlState == null) "Databasefeil uten gyldig SQLSTATE." else "Databasefeil (SQLSTATE $sqlState)."
                }
                is InterruptedException -> "Behandlingen ble avbrutt."
                else -> "Uventet feil ved behandling av trekkmeldingen."
            }
        try {
            trekkService.registrerFeiletLagring(trekkBevisId, feilmelding)
        } catch (registreringsfeil: Exception) {
            if (registreringsfeil !== exception) exception.addSuppressed(registreringsfeil)
            open.error("Kunne ikke registrere feilstatus for trekkbevis $trekkBevisId")
            sensitive.error("Registrering av feilstatus for trekkbevis $trekkBevisId feilet", registreringsfeil)
            throw exception
        }
    }
}
