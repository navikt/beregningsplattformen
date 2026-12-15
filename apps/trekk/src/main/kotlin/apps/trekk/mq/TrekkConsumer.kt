package apps.trekk.mq

import java.sql.SQLException
import java.sql.SQLRecoverableException
import java.sql.SQLTransientException

import kotlinx.serialization.SerializationException

import apps.trekk.Metrics
import apps.trekk.TrekkService
import apps.trekk.dto.TrekkDTO
import com.ibm.mq.jakarta.jms.MQQueue
import jakarta.jms.Destination
import jakarta.jms.JMSContext
import jakarta.jms.Message
import jakarta.jms.Queue
import jakarta.jms.TextMessage
import libs.kotlinx.KotlinxJson
import libs.log.open
import libs.log.sensitive
import libs.mq.DefaultMQConsumer
import libs.mq.DefaultMQProducer
import libs.mq.MQ

private const val TID_MELLOM_RETRY = 1_000L
private const val MAX_FORSOEK = 3

class TrekkConsumer(
    private val trekkService: TrekkService,
    mq: MQ,
    listenerQueue: MQQueue,
    errorQueue: MQQueue,
    private val ventFoerNyttForsoek: (Long) -> Unit = { Thread.sleep(it) },
) : AutoCloseable {
    private val consumer = DefaultMQConsumer(mq, listenerQueue, open, ::onMessage)
    private val errorProducer = DefaultMQProducer(mq, errorQueue, open)

    fun start() {
        consumer.start()
    }

    override fun close() {
        consumer.close()
    }

    private fun onMessage(
        message: TextMessage,
        context: JMSContext,
    ) {
        val jmsMessage =
            runCatching { message.getBody(String::class.java) }
                .getOrElse { exception ->
                    open.error("Kunne ikke lese beregningsdata. ${message.logContext()}. Feil:", exception)
                    sensitive.error("Parsing av trekkvedtaksmelding fra OppdragZ feilet: $message")
                    throw exception
                }
        val meldingsId = checkNotNull(message.jmsMessageID) { "JMS-meldingen mangler meldings-ID" }
        var trekkBevisId: Long? = null
        var trekkbehandlingStartet = false
        try {
            medDatabaseRetry(meldingsId) {
                trekkbehandlingStartet = false
                val bevisId = lagreBevis(jmsMessage, meldingsId)
                trekkBevisId = bevisId
                trekkbehandlingStartet = true
                val trekkWrapper = KotlinxJson.decodeFromString<TrekkDTO>(jmsMessage)
                val trekk = trekkWrapper.trekk ?: throw IllegalArgumentException("Trekkdata mangler i meldingen")
                trekkService.lagEllerOppdaterTrekkvedtak(trekk, bevisId)
            }
        } catch (exception: Exception) {
            trekkBevisId?.let { registrerFeil(it, exception) }
            if (!trekkbehandlingStartet) throw exception
            val ugyldigMelding =
                exception is SerializationException ||
                    exception is IllegalArgumentException ||
                    (exception is SQLException && exception.sqlState?.startsWith("22") == true)
            open.error("Prosessering av trekkmeldingen $meldingsId feilet", exception)
            sensitive.error("Mottatt trekkvedtak fra OppdragZ feilet: $jmsMessage")
            if (!ugyldigMelding) throw exception
            errorProducer.produce(jmsMessage, context)
            Metrics.trekkFeiletCounter.inc()
            return
        }
        Metrics.trekkOkCounter.inc()
    }

    private fun lagreBevis(
        jmsMessage: String,
        meldingsId: String,
    ): Long =
        try {
            sensitive.info("Mottatt trekkvedtak fra OppdragZ: $jmsMessage")
            trekkService.lagreTrekkvedtakBevis(jmsMessage, meldingsId)
        } catch (exception: Exception) {
            open.error("Kunne ikke lagre bevis for trekkmeldingen $meldingsId", exception)
            sensitive.error("Lagring av bevis for mottatt trekkmelding fra OppdragZ feilet: $jmsMessage")
            throw exception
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

    private fun medDatabaseRetry(
        meldingsId: String,
        behandle: () -> Unit,
    ) {
        val maksAntallForsoek = MAX_FORSOEK
        var forsoek = 1
        while (true) {
            try {
                behandle()
                return
            } catch (exception: SQLException) {
                if (!exception.erMidlertidig() || forsoek >= maksAntallForsoek) throw exception
                val ventetidMillis = forsoek * TID_MELLOM_RETRY
                open.warn(
                    "Midlertidig databasefeil for trekkmeldingen $meldingsId (SQLSTATE ${exception.sqlState}). " +
                        "Venter $ventetidMillis ms før forsøk ${forsoek + 1} av $maksAntallForsoek.",
                )
                try {
                    ventFoerNyttForsoek(ventetidMillis)
                } catch (exception: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw exception
                }
                forsoek++
            }
        }
    }

    private fun SQLException.erMidlertidig(): Boolean {
        if (sqlState?.startsWith("22") == true) return false
        return this is SQLTransientException ||
            this is SQLRecoverableException ||
            sqlState?.startsWith("08") == true ||
            sqlState?.startsWith("40") == true ||
            sqlState in setOf("55P03", "57P01", "57P02", "57P03")
    }

    private fun Message.logContext(): String = "messageId=${jmsMessageID ?: "ukjent"}, replyTo=${jmsReplyTo?.destinationName() ?: "mangler"}"

    private fun Destination.destinationName(): String =
        when (this) {
            is Queue -> queueName
            else -> toString()
        }
}
