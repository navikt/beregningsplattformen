package apps.beregningsplattform.skattekort.intern

import java.sql.SQLException
import java.util.UUID

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.jdbi.v3.core.ConnectionException
import org.slf4j.LoggerFactory

@OptIn(ExperimentalCoroutinesApi::class)
internal class SkattekortUtsendingTest :
    FunSpec({
        test("tømmer bare et avgrenset antall rader per kjøring og reserverer ikke neste rad på forhånd") {
            runTest {
                val ko = Testkoe(101)
                val arbeider =
                    utsending(ko, mutableListOf()) {
                        ko.plukk shouldBe ko.sendte + 1
                        SkattekortSenderesultat.SENDT
                    }

                arbeider.toem()
                ko.sendte shouldBe 100
                ko.plukk shouldBe 100
                arbeider.toem()
                ko.sendte shouldBe 101
            }
        }

        test("fullfører påbegynt sending uten å plukke nye rader etter tidsgrensen") {
            runTest {
                val ko = Testkoe(2)
                val arbeider =
                    utsending(ko, mutableListOf()) {
                        delay(25_000)
                        SkattekortSenderesultat.SENDT
                    }
                arbeider.toem()
                ko.sendte shouldBe 1
                ko.plukk shouldBe 1
            }
        }

        test("plukker ikke nye bestillinger etter fem avhengighetsfeil før pausen er over") {
            runTest {
                val ko = Testkoe(6)
                val arbeider =
                    utsending(ko, mutableListOf()) {
                        if (ko.plukk <= 5) SkattekortSenderesultat.HTTP_SERVERFEIL else SkattekortSenderesultat.SENDT
                    }

                arbeider.toem()
                ko.utsatte shouldBe 5
                advanceTimeBy(30.seconds)
                arbeider.toem()
                ko.plukk shouldBe 5
                advanceTimeBy(30.seconds + 1.milliseconds)
                arbeider.toem()
                ko.sendte shouldBe 1
            }
        }

        listOf(false to "tom kø", true to "databasefeil").forEach { (feiletPlukk, tilfelle) ->
            test("frigir tillatelsen når plukk etter pausen gir $tilfelle") {
                runTest {
                    val ko = Testkoe(5)
                    val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                    val arbeider =
                        utsending(ko, hendelser) {
                            if (ko.plukk <= 5) SkattekortSenderesultat.HTTP_SERVERFEIL else SkattekortSenderesultat.SENDT
                        }

                    arbeider.toem()
                    advanceTimeBy(60.seconds + 1.milliseconds)
                    ko.feiletPlukk = feiletPlukk
                    arbeider.toem()
                    ko.plukk shouldBe 6
                    hendelser.filterIsInstance<SkattekortUtsendingshendelse.Forsoek>() shouldHaveSize 5

                    ko.feiletPlukk = false
                    ko.klare = 1
                    arbeider.toem()
                    ko.sendte shouldBe 1
                }
            }
        }

        test("logger én sanitert feil når bryteren åpner, ikke for hvert mislykkede forsøk") {
            runTest {
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                medLogg { logg ->
                    val utfall = SkattekortSenderesultat.HTTP_SERVERFEIL
                    val arbeider = utsending(Testkoe(6), hendelser) { utfall }
                    arbeider.toem()
                    arbeider.toem()

                    logg shouldHaveSize 1
                    val feil = logg.single()
                    feil.level shouldBe Level.ERROR
                    feil.formattedMessage.contains(utfall.name) shouldBe true
                    feil.formattedMessage.contains(SYNTETISK_PERSONIDENT) shouldBe false
                    feil.throwableProxy shouldBe null
                    hendelser.filterIsInstance<SkattekortUtsendingshendelse.BryterAapnet>() shouldBe
                        listOf(SkattekortUtsendingshendelse.BryterAapnet(utfall))
                }
            }
        }

        test("vanlig HTTP-avvisning utsetter bestillingen uten å telle som avhengighetsfeil") {
            runTest {
                val ko = Testkoe(1)
                val registry = SimpleMeterRegistry()
                utsending(ko, mutableListOf(), registry) { SkattekortSenderesultat.HTTP_AVVIST }.use { arbeider ->
                    arbeider.toem()
                    ko.utsatte shouldBe 1
                    registry.bryterkall("successful") shouldBe 1L
                    registry.bryterkall("failed") shouldBe 0L
                }
            }
        }

        test("databasefeil ved plukk og kvittering avslutter tømmingen uten å telle som bryterkall") {
            runTest {
                val ko = Testkoe(2).apply { feiletPlukk = true }
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                val registry = SimpleMeterRegistry()
                utsending(ko, hendelser, registry) { SkattekortSenderesultat.SENDT }.use { arbeider ->
                    arbeider.toem()
                    ko.plukk shouldBe 1
                    hendelser shouldBe listOf(SkattekortUtsendingshendelse.Databasefeil(Databaseoperasjon.PLUKK))
                    registry.bryterkall("successful") shouldBe 0L
                    registry.bryterkall("failed") shouldBe 0L

                    ko.feiletPlukk = false
                    ko.feiletKvittering = true
                    arbeider.toem()
                    ko.plukk shouldBe 2
                    hendelser.drop(1) shouldBe
                        listOf(
                            SkattekortUtsendingshendelse.Forsoek(SkattekortSenderesultat.SENDT),
                            SkattekortUtsendingshendelse.Databasefeil(Databaseoperasjon.KVITTER),
                        )
                    registry.bryterkall("successful") shouldBe 1L
                    registry.bryterkall("failed") shouldBe 0L

                    ko.feiletKvittering = false
                    arbeider.toem()
                    ko.sendte shouldBe 1
                    arbeider.koestatus() shouldBe SkattekortKoestatus(0, 0.0)
                    ko.statistikkall shouldBe 1
                }
            }
        }

        test("kansellering under sending lar leasen stå og gir ingen målt sendefeil") {
            runTest {
                val ko = Testkoe(1)
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                val jobb = launch { utsending(ko, hendelser) { awaitCancellation() }.toem() }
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
                val ko = Testkoe(1).apply { kansellerVedPlukk = true }
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                var sendeforsoek = 0
                val jobb =
                    launch {
                        utsending(ko, hendelser) {
                            sendeforsoek++
                            SkattekortSenderesultat.SENDT
                        }.toem()
                    }
                jobb.join()
                ko.plukk shouldBe 1
                sendeforsoek shouldBe 0
                hendelser shouldBe emptyList()
            }
        }

        test("kansellert prøveforsøk gir ingen kvittering eller utfall og frigir tillatelsen") {
            runTest {
                val ko = Testkoe(7)
                val hendelser = mutableListOf<SkattekortUtsendingshendelse>()
                val arbeider =
                    utsending(ko, hendelser) {
                        when (ko.plukk) {
                            6 -> awaitCancellation()
                            7 -> SkattekortSenderesultat.SENDT
                            else -> SkattekortSenderesultat.TOKENFEIL
                        }
                    }
                arbeider.toem()
                advanceTimeBy(60.seconds + 1.milliseconds)
                val jobb = launch { arbeider.toem() }
                runCurrent()
                ko.plukk shouldBe 6
                jobb.cancelAndJoin()
                ko.sendte shouldBe 0
                ko.utsatte shouldBe 5
                hendelser.filterIsInstance<SkattekortUtsendingshendelse.Forsoek>() shouldHaveSize 5
                arbeider.toem()
                ko.sendte shouldBe 1
                hendelser.filterIsInstance<SkattekortUtsendingshendelse.BryterAapnet>() shouldHaveSize 1
            }
        }
    })

private fun MeterRegistry.bryterkall(utfall: String): Long = get("resilience4j.circuitbreaker.calls").tags("name", "skattekort-utsending", "kind", utfall).timer().count()

private fun TestScope.utsending(
    ko: Testkoe,
    hendelser: MutableList<SkattekortUtsendingshendelse>,
    registry: MeterRegistry? = null,
    send: suspend (SkattekortBestillingRequest) -> SkattekortSenderesultat,
): SkattekortUtsending = SkattekortUtsending(ko, send, { hendelser.add(it) }, testScheduler.timeSource, registry)

internal class Testkoe(
    var klare: Int,
) : SkattekortUtsendingskoe {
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
    val nivaa = logger.level
    appender.start()
    logger.level = Level.TRACE
    logger.addAppender(appender)
    try {
        test(appender.list)
    } finally {
        logger.detachAppender(appender)
        logger.level = nivaa
        appender.stop()
    }
}
