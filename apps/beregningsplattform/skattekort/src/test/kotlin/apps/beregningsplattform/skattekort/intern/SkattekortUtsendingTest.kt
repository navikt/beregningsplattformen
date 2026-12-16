package apps.beregningsplattform.skattekort.intern

import java.sql.SQLException
import java.util.UUID

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

import apps.beregningsplattform.skattekort.TestUtil.SYNTETISK_PERSONIDENT
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jdbi.v3.core.ConnectionException
import org.slf4j.LoggerFactory

@OptIn(ExperimentalCoroutinesApi::class)
internal class SkattekortUtsendingTest :
    FunSpec({
        test("åpner etter fem feil, venter seksti sekunder, og prøver først når en rad er klar") {
            runTest {
                val ko = Testkø(5)
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                val utfall =
                    ArrayDeque(
                        List(6) { SkattekortSenderesultat.HTTP_SERVERFEIL } +
                            listOf(SkattekortSenderesultat.HTTP_AVVIST, SkattekortSenderesultat.SENDT),
                    )
                medLogg { logg ->
                    val jobb = launch { utsending(ko, hendelser) { utfall.removeFirst() }.kjør() }
                    runCurrent()
                    ko.plukk shouldBe 5
                    ko.utsatte shouldBe 5
                    logg shouldHaveSize 1
                    hendelser.count { it == SkattekortUtsendingshendelse.BryterHoppetOver } shouldBe 1
                    advanceTimeBy(59_999)
                    runCurrent()
                    ko.plukk shouldBe 5
                    advanceTimeBy(2)
                    runCurrent()
                    ko.plukk shouldBe 6
                    logg shouldHaveSize 1
                    hendelser.filterIsInstance<SkattekortUtsendingshendelse.Brytertilstand>().map { it.tilstand } shouldBe
                        listOf(Tilstand.ÅPEN)
                    ko.feiletPlukk = true
                    advanceTimeBy(5_000)
                    runCurrent()
                    ko.plukk shouldBe 7
                    hendelser.last() shouldBe SkattekortUtsendingshendelse.Databasefeil(Databaseoperasjon.PLUKK)
                    ko.feiletPlukk = false
                    ko.klare = 1
                    advanceTimeBy(5_000)
                    runCurrent()
                    ko.utsatte shouldBe 6
                    logg shouldHaveSize 2
                    ko.klare = 2
                    advanceTimeBy(59_999)
                    runCurrent()
                    ko.plukk shouldBe 8
                    advanceTimeBy(2)
                    runCurrent()
                    ko.utsatte shouldBe 7
                    ko.sendte shouldBe 1
                    ko.statistikkall shouldBe 0
                    logg.map { it.level } shouldBe listOf(Level.ERROR, Level.ERROR)
                    logg.forEach {
                        it.formattedMessage.contains("HTTP_SERVERFEIL") shouldBe true
                        it.formattedMessage.contains("60") shouldBe true
                        it.formattedMessage.contains(SYNTETISK_PERSONIDENT) shouldBe false
                        it.throwableProxy shouldBe null
                    }
                    hendelser.filterIsInstance<SkattekortUtsendingshendelse.Brytertilstand>().map { it.tilstand } shouldBe
                        listOf(Tilstand.ÅPEN, Tilstand.PRØVE, Tilstand.ÅPEN, Tilstand.PRØVE, Tilstand.LUKKET)
                    hendelser.filterIsInstance<SkattekortUtsendingshendelse.BryterÅpnet>() shouldHaveSize 2
                    jobb.cancelAndJoin()
                }
            }
        }

        test("vanlig avvisning og vellykket sending bryter rekken, uten logger for radforsøk") {
            runTest {
                val utfall =
                    List(4) { SkattekortSenderesultat.TOKENFEIL } +
                        SkattekortSenderesultat.HTTP_AVVIST +
                        List(4) { SkattekortSenderesultat.TRANSPORTFEIL } +
                        SkattekortSenderesultat.SENDT +
                        List(4) { SkattekortSenderesultat.TIDSAVBRUDD }
                val ko = Testkø(utfall.size)
                val rest = ArrayDeque(utfall)
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                medLogg { logg ->
                    val jobb = launch { utsending(ko, hendelser) { rest.removeFirst() }.kjør() }
                    runCurrent()
                    ko.utsatte shouldBe utfall.size - 1
                    ko.sendte shouldBe 1
                    hendelser shouldBe utfall.map { SkattekortUtsendingshendelse.Forsøk(it) }
                    logg shouldHaveSize 0
                    jobb.cancelAndJoin()
                }
            }
        }

        test("databasefeil ved plukk og kvittering gir fem sekunders venting uten å åpne bryteren") {
            runTest {
                val ko = Testkø(2).apply { feiletPlukk = true }
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                val arbeider = utsending(ko, hendelser) { SkattekortSenderesultat.SENDT }
                val jobb = launch { arbeider.kjør() }
                runCurrent()
                ko.plukk shouldBe 1
                hendelser shouldBe listOf(SkattekortUtsendingshendelse.Databasefeil(Databaseoperasjon.PLUKK))
                ko.feiletPlukk = false
                ko.feiletKvittering = true
                advanceTimeBy(5_000)
                runCurrent()
                ko.plukk shouldBe 2
                hendelser.drop(1) shouldBe
                    listOf(
                        SkattekortUtsendingshendelse.Forsøk(SkattekortSenderesultat.SENDT),
                        SkattekortUtsendingshendelse.Databasefeil(Databaseoperasjon.KVITTER),
                    )
                ko.feiletKvittering = false
                advanceTimeBy(5_000)
                runCurrent()
                ko.sendte shouldBe 1
                arbeider.koestatus() shouldBe SkattekortKoestatus(0, 0.0)
                ko.statistikkall shouldBe 1
                jobb.cancelAndJoin()
            }
        }

        test("kansellering under sending lar leasen stå og gir ingen målt sendefeil") {
            runTest {
                val ko = Testkø(1)
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                val jobb = launch { utsending(ko, hendelser) { awaitCancellation() }.kjør() }
                runCurrent()
                ko.plukk shouldBe 1
                jobb.cancelAndJoin()
                hendelser shouldHaveSize 0
                ko.utsatte shouldBe 0
                ko.sendte shouldBe 0
            }
        }

        test("kansellering ved plukk starter ikke sending") {
            runTest {
                val ko = Testkø(1).apply { kansellerVedPlukk = true }
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                var sendeforsøk = 0
                val jobb =
                    launch {
                        utsending(ko, hendelser) {
                            sendeforsøk++
                            SkattekortSenderesultat.SENDT
                        }.kjør()
                    }
                jobb.join()
                ko.plukk shouldBe 1
                sendeforsøk shouldBe 0
                hendelser shouldBe emptyList()
            }
        }

        test("kansellering av prøveforsøket teller ikke som en gjenåpning") {
            runTest {
                val ko = Testkø(6)
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                medLogg { logg ->
                    val arbeider =
                        utsending(ko, hendelser) {
                            if (ko.plukk == 6) awaitCancellation()
                            SkattekortSenderesultat.TOKENFEIL
                        }
                    val jobb = launch { arbeider.kjør() }
                    advanceTimeBy(60_001)
                    runCurrent()
                    ko.plukk shouldBe 6
                    jobb.cancelAndJoin()
                    ko.utsatte shouldBe 5
                    hendelser.filterIsInstance<SkattekortUtsendingshendelse.Forsøk>() shouldHaveSize 5
                    hendelser.filterIsInstance<SkattekortUtsendingshendelse.Brytertilstand>().map { it.tilstand } shouldBe
                        listOf(Tilstand.ÅPEN, Tilstand.PRØVE)
                    logg shouldHaveSize 1
                }
            }
        }

        test("etter kansellert prøveforsøk kan neste rad prøves uten en ny pause") {
            runTest {
                val ko = Testkø(7)
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                val arbeider =
                    utsending(ko, hendelser) {
                        when (ko.plukk) {
                            6 -> awaitCancellation()
                            7 -> SkattekortSenderesultat.SENDT
                            else -> SkattekortSenderesultat.TOKENFEIL
                        }
                    }
                val jobb = launch { arbeider.kjør() }
                advanceTimeBy(60_001)
                runCurrent()
                jobb.cancelAndJoin()
                val nyJobb = launch { arbeider.kjør() }
                runCurrent()
                ko.sendte shouldBe 1
                hendelser.filterIsInstance<SkattekortUtsendingshendelse.Brytertilstand>().map { it.tilstand } shouldBe
                    listOf(Tilstand.ÅPEN, Tilstand.PRØVE, Tilstand.LUKKET)
                nyJobb.cancelAndJoin()
            }
        }
    })

private fun TestScope.utsending(
    ko: Testkø,
    hendelser: MutableList<SkattekortUtsendingshendelse>,
    send: suspend (SkattekortBestillingRequest) -> SkattekortSenderesultat,
): SkattekortUtsending = SkattekortUtsending(ko, send, { hendelser.add(it) }, testScheduler.timeSource)

internal class Testkø(
    var klare: Int,
) : SkattekortUtsendingskø {
    var plukk = 0
    var sendte = 0
    var utsatte = 0
    var statistikkall = 0
    var feiletPlukk = false
    var feiletKvittering = false
    var kansellerVedPlukk = false

    override suspend fun plukk(): PlukketSkattekortbestilling? {
        plukk++
        if (feiletPlukk) throw ConnectionException(SQLException("syntetisk databasefeil"))
        if (klare == 0) return null
        klare--
        if (kansellerVedPlukk) currentCoroutineContext().cancel()
        return PlukketSkattekortbestilling(plukk.toLong(), SYNTETISK_PERSONIDENT, 2026, UUID(0, plukk.toLong()))
    }

    override suspend fun kvitter(
        bestilling: PlukketSkattekortbestilling,
        sendt: Boolean,
    ) {
        if (feiletKvittering) throw ConnectionException(SQLException("syntetisk databasefeil"))
        if (sendt) sendte++ else utsatte++
    }

    override suspend fun koestatus(): SkattekortKoestatus {
        statistikkall++
        return SkattekortKoestatus(klare.toLong(), 0.0)
    }
}

private suspend fun medLogg(test: suspend (List<ILoggingEvent>) -> Unit) {
    val logger = LoggerFactory.getLogger(SkattekortUtsendingsbryter::class.java) as Logger
    val appender = ListAppender<ILoggingEvent>()
    val nivå = logger.level
    appender.start()
    logger.level = Level.TRACE
    logger.addAppender(appender)
    try {
        test(appender.list)
    } finally {
        logger.detachAppender(appender)
        logger.level = nivå
        appender.stop()
    }
}
