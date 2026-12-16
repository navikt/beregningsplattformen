package apps.beregningsplattform.skattekort.intern

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry

@OptIn(ExperimentalCoroutinesApi::class)
internal class SkattekortUtsendingsmetrikkerTest :
    FunSpec({
        test("måler køen separat og måler ikke på nytt når metrikker leses") {
            runTest {
                val registry = SimpleMeterRegistry()
                val metrikker = SkattekortUtsendingsmetrikker(registry)
                val antall = registry.get("skattekort.utsending.ko.antall").gauge()
                val eldste = registry.get("skattekort.utsending.ko.eldste").gauge()
                var målinger = 0
                antall.value().isNaN() shouldBe true
                val jobb =
                    launch {
                        metrikker.oppdaterKøstatus {
                            if (++målinger == 1) SkattekortKoestatus(4, 1_900.0) else null
                        }
                    }
                runCurrent()
                repeat(2) {
                    antall.value() shouldBe 4.0
                    eldste.value() shouldBe 1_900.0
                }
                målinger shouldBe 1
                advanceTimeBy(30_000)
                runCurrent()
                målinger shouldBe 2
                eldste.value().isNaN() shouldBe true
                jobb.cancelAndJoin()
            }
        }

        test("teller sendeforsøk, bryteråpning, hopp over plukk og databasefeil separat") {
            val registry = SimpleMeterRegistry()
            val metrikker = SkattekortUtsendingsmetrikker(registry)
            metrikker.registrer(SkattekortUtsendingshendelse.Forsøk(SkattekortSenderesultat.HTTP_SERVERFEIL))
            metrikker.registrer(SkattekortUtsendingshendelse.BryterÅpnet(SkattekortSenderesultat.HTTP_SERVERFEIL))
            metrikker.registrer(SkattekortUtsendingshendelse.Brytertilstand(Tilstand.ÅPEN))
            metrikker.registrer(SkattekortUtsendingshendelse.BryterHoppetOver)
            metrikker.registrer(SkattekortUtsendingshendelse.Databasefeil(Databaseoperasjon.PLUKK))

            fun teller(
                navn: String,
                nøkkel: String,
                verdi: String,
            ) = registry.get("skattekort.utsending.$navn").tag(nøkkel, verdi).counter()

            fun brytertilstand(tilstand: String) = registry.get("skattekort.utsending.bryter.tilstand").tag("tilstand", tilstand).gauge()

            teller("forsok", "utfall", "http_serverfeil").count() shouldBe 1.0
            teller("bryter.apnet", "utfall", "http_serverfeil").count() shouldBe 1.0
            registry.get("skattekort.utsending.bryter.hoppet.over").counter().count() shouldBe 1.0
            brytertilstand("åpen").value() shouldBe 1.0
            brytertilstand("lukket").value() shouldBe 0.0
            teller("databasefeil", "operasjon", "plukk").count() shouldBe 1.0
        }
    })
