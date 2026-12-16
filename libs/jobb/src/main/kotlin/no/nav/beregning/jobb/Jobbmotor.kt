package no.nav.beregning.jobb

import java.io.Closeable
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

import kotlin.concurrent.thread

import mu.KotlinLogging
import org.jdbi.v3.core.Jdbi
import org.slf4j.MDC

import no.nav.beregning.jobb.arkiv.ArkiverFerdige
import no.nav.beregning.jobb.mdc.JobbLogginfoProvider
import no.nav.beregning.jobb.mdc.NoExtraLogInfoProvider
import no.nav.beregning.jobb.trace.JobbTracer

private val log = KotlinLogging.logger {}

/**
 * Batch-plukkende motor: én poller henter [batchStorrelse] klare jobber i én kort transaksjon,
 * committer plukkingen (status PLUKKET), og legger dem på en intern kø. En worker-pool med
 * [antallWorkere] tråder utfører hver jobb i SIN EGEN transaksjon (FERDIG eller FEILET).
 *
 * Fordi plukkingen committes, holdes ingen DB-lås under utførelsen — samtidighet er frikoblet fra
 * antall DB-tilkoblinger. Prisen er at Postgres ikke lenger frigjør en jobb automatisk ved krasj:
 * en [reaper] kjører periodisk og setter jobber som har stått PLUKKET lenger enn [reaperTimeout]
 * tilbake til KLAR.
 *
 * Dimensjonering: pollingen bruker 1 tilkobling kort, hver worker 1 tilkobling mens den kjører,
 * reaperen 1 kort. Pool bør være >= antallWorkere + 1.
 */
class Jobbmotor(
    dataSource: DataSource,
    private val registry: Jobbregister,
    private val antallWorkere: Int = 8,
    private val batchStorrelse: Int = 20,
    private val pollInterval: Duration = Duration.ofSeconds(2),
    private val tomKoBackoff: Duration = Duration.ofSeconds(10),
    private val reaperTimeout: Duration = Duration.ofMinutes(30),
    private val reaperInterval: Duration = Duration.ofMinutes(5),
    private val logInfoProvider: JobbLogginfoProvider = NoExtraLogInfoProvider,
    private val arkiverEldreEnn: Duration = Duration.ofDays(7),
    private val arkivInterval: Duration = Duration.ofHours(1),
) : Closeable {
    private val jdbi: Jdbi = Jdbi.create(dataSource)
    private val arkiverer = ArkiverFerdige(jdbi, arkiverEldreEnn)

    // Begrenset kø med CallerRunsPolicy: fylles køen opp, bremses polleren naturlig (backpressure),
    // så vi aldri plukker flere jobber enn workerne rekker å kjøre.
    private val workers =
        ThreadPoolExecutor(
            antallWorkere,
            antallWorkere,
            0L,
            TimeUnit.MILLISECONDS,
            LinkedBlockingQueue(batchStorrelse),
            ThreadPoolExecutor.CallerRunsPolicy(),
        )
    private val reaperExecutor = Executors.newScheduledThreadPool(2)

    @Volatile
    private var kjorer = false

    fun start() {
        kjorer = true
        thread(name = "task-poller", isDaemon = true) { pollLoop() }
        reaperExecutor.scheduleWithFixedDelay(
            ::kjorReaper,
            reaperInterval.toMillis(),
            reaperInterval.toMillis(),
            TimeUnit.MILLISECONDS,
        )
        reaperExecutor.scheduleWithFixedDelay(
            ::kjorArkivering,
            arkivInterval.toMillis(),
            arkivInterval.toMillis(),
            TimeUnit.MILLISECONDS,
        )
        log.info { "Jobbmotor startet: $antallWorkere workere, batch=$batchStorrelse" }
    }

    private fun pollLoop() {
        while (kjorer) {
            val antallPlukket =
                try {
                    plukkOgKjorBatch()
                } catch (e: Exception) {
                    log.error(e) { "Uventet feil i plukkeløkken" }
                    0
                }
            val ventetid = if (antallPlukket > 0) pollInterval else tomKoBackoff
            Thread.sleep(ventetid.toMillis())
        }
    }

    /**
     * Plukk en batch i én kort transaksjon (committes ved retur fra useTransaction), og send hver
     * jobb til worker-poolen. Returnerer antall plukket.
     */
    private fun plukkOgKjorBatch(): Int {
        val batch =
            jdbi.inTransaction<List<Jobbrad>, Exception> { handle ->
                JobbRepository(handle).plukkBatch(batchStorrelse)
            }
        batch.forEach { record -> workers.execute { kjorJobb(record) } }
        return batch.size
    }

    /**
     * Utfør én plukket jobb i sin egen transaksjon. Lykkes den: FERDIG. Kaster den: feilen
     * registreres (antall_forsok++, FEILET, backoff) i en egen transaksjon.
     *
     * At-least-once: en krasj etter at utfor() har gjort en ekstern sideeffekt, men før FERDIG
     * er committet, fører til at jobben kjøres på nytt. Dette gjelder uansett plukkestrategi, så
     * Jobb.utfor MÅ være idempotent. Med reaper er gjenkjøringsvinduet opptil reaperTimeout; uten
     * reaper var det nær umiddelbart. Kravet er det samme, kun deteksjonstiden er lengre.
     */
    private fun kjorJobb(record: Jobbrad) {
        val type = registry.parse(record.type)
        val mdcFelter = logInfoProvider.hentInformasjon(record.toInput())?.felterMedVerdi ?: emptyMap()
        mdcFelter.forEach { (k, v) -> MDC.put(k, v) }
        try {
            val jobb = type.konstruer()
            JobbTracer.span(record) {
                jdbi.useTransaction<Exception> { handle ->
                    jobb.utfor(record.toInput(), handle)
                    val repo = JobbRepository(handle)
                    val cron = type.cron
                    if (cron != null) {
                        // Cron-jobb: marker ferdig og planlegg neste kjøring av samme type.
                        val neste = cron.nextLocalDateTimeAfter(LocalDateTime.now())
                        repo.reskedulerCron(record, neste)
                    } else {
                        repo.markerFerdig(record.id)
                    }
                }
            }
            log.info { "Jobb ${record.id} (${record.type}) ferdig" }
        } catch (e: Exception) {
            registrerFeil(record, e)
        } finally {
            mdcFelter.keys.forEach { MDC.remove(it) }
        }
    }

    private fun registrerFeil(
        record: Jobbrad,
        e: Exception,
    ) {
        val type = registry.parse(record.type)
        // Logg/lagre aldri payload. Kun exception-type og melding.
        val feilmelding = "${e.javaClass.simpleName}: ${e.message}"
        try {
            jdbi.useTransaction<Exception> { handle ->
                JobbRepository(handle).markerFeilet(record.id, type.retries, type.retryBackoff, feilmelding)
            }
            log.warn { "Jobb ${record.id} (${record.type}) feilet, forsøk registrert" }
        } catch (feilException: Exception) {
            log.error(feilException) { "Klarte ikke registrere feil for jobb ${record.id}" }
        }
    }

    private fun kjorReaper() {
        try {
            val antall = jdbi.inTransaction<Int, Exception> { JobbRepository(it).resettHengende(reaperTimeout) }
            if (antall > 0) log.warn { "Reaper resatte $antall hengende PLUKKET-jobber" }
        } catch (e: Exception) {
            log.error(e) { "Reaper feilet" }
        }
    }

    private fun kjorArkivering() {
        try {
            arkiverer.arkiver()
        } catch (e: Exception) {
            log.error(e) { "Arkivering feilet" }
        }
    }

    fun stop(timeout: Duration = Duration.ofSeconds(10)) {
        kjorer = false
        workers.shutdown()
        reaperExecutor.shutdown()
        if (!workers.awaitTermination(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            workers.shutdownNow()
        }
        reaperExecutor.shutdownNow()
        log.info { "Jobbmotor stoppet" }
    }

    override fun close() = stop()
}
