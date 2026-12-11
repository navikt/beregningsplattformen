package libs.oppdrag.intern

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.oppdrag.UgyldigInnsendingException
import libs.oppdrag.hjelpefunksjoner.linje
import libs.oppdrag.hjelpefunksjoner.oppdragstidslinje
import libs.oppdrag.hjelpefunksjoner.satser
import libs.oppdrag.hjelpefunksjoner.skalVæreLik
import libs.oppdrag.xml.TfradragTillegg.F
import libs.oppdrag.xml.TfradragTillegg.T
import libs.tid.januar
import libs.tid.til
import org.junit.jupiter.api.assertThrows

class SatserTest :
    FunSpec({

        test("Fradrag") {
            val oppdragstidslinje =
                oppdragstidslinje(
                    kodeFagområde = "NoenSomKanSendeFradrag",
                    linjer =
                        listOf(
                            linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = null, fradragTillegg = F, delytelseId = "1"),
                        ),
                )
            oppdragstidslinje.satser() skalVæreLik mapOf(1.januar(2024) til 31.januar(2024) to setOf(-100))
        }

        test("Tillegg") {
            val oppdragstidslinje =
                oppdragstidslinje(
                    kodeFagområde = "SP",
                    linjer =
                        listOf(
                            linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = null, fradragTillegg = T, delytelseId = "1"),
                        ),
                )
            oppdragstidslinje.satser() skalVæreLik mapOf(1.januar(2024) til 31.januar(2024) to setOf(100))
        }

        test("Negativ sats") {
            val feil =
                assertThrows<UgyldigInnsendingException> {
                    oppdragstidslinje(
                        kodeFagområde = "NoenSomKanSendeFradrag",
                        linjer =
                            listOf(
                                linje(fom = 1.januar, tom = 31.januar, sats = -100, vedtakssats = null, delytelseId = "1"),
                            ),
                    )
                }
            feil.message shouldBe "oppdrags-linje-150 med delytelseId 1 har negativ sats. Om det skal være et fradrag må fradragTillegg settes til 'F'"
        }
    })
