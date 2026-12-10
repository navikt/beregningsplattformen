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
import libs.tid.oktober
import libs.tid.til
import org.junit.jupiter.api.assertThrows

class SatserTest :
    FunSpec({

        test("Arbeidsavklaringspenger må sette vedtakssats") {
            val feil =
                assertThrows<UgyldigInnsendingException> {
                    oppdragstidslinje(
                        kodeFagområde = "AAP",
                        linjer =
                            listOf(
                                linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = null, delytelseId = "1"),
                            ),
                    )
                }
            feil.message shouldBe "oppdrags-linje-150 med delytelseId 1 mangler vedtakssats157. Det må settes for fagområde AAP"
        }

        test("Dagpenger må sette vedtakssats") {
            val feil =
                assertThrows<UgyldigInnsendingException> {
                    oppdragstidslinje(
                        kodeFagområde = "DP",
                        linjer =
                            listOf(
                                linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = null, delytelseId = "1"),
                            ),
                    )
                }
            feil.message shouldBe "oppdrags-linje-150 med delytelseId 1 mangler vedtakssats157. Det må settes for fagområde DP"
        }

        test("Andre ytelser kan ikke sette vedtakssats") {
            val feil =
                assertThrows<UgyldigInnsendingException> {
                    oppdragstidslinje(
                        kodeFagområde = "IKKE_AAP_ELLER_DP",
                        linjer =
                            listOf(
                                linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = 100, delytelseId = "1"),
                            ),
                    )
                }
            feil.message shouldBe "oppdrags-linje-150 med delytelseId 1 har vedtakssats157. Det kan ikke settes for fagområde IKKE_AAP_ELLER_DP"
        }

        test("Vedtakssats kan ikke settes i kombinasjon med fradrag") {
            val feil =
                assertThrows<UgyldigInnsendingException> {
                    oppdragstidslinje(
                        kodeFagområde = "AAP",
                        linjer =
                            listOf(
                                linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = 100, fradragTillegg = F, delytelseId = "1"),
                            ),
                    )
                }
            feil.message shouldBe "oppdrags-linje-150 med delytelseId 1 har vedtakssats og fradrag. Dette kan ikke kombineres"
        }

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

        test("Negativ vedtakssats") {
            val feil =
                assertThrows<UgyldigInnsendingException> {
                    oppdragstidslinje(
                        kodeFagområde = "AAP",
                        linjer =
                            listOf(
                                linje(fom = 12.oktober(2026), tom = 31.oktober(2026), sats = 100, vedtakssats = -100, delytelseId = "1"),
                            ),
                    )
                }
            feil.message shouldBe
                """
                oppdrags-linje-150 med delytelseId 1 har negativ vedtakssats
                oppdrags-linje-150 med delytelseId 1 har vedtakssats lave enn sats
                """.trimIndent()
        }

        test("Arbeidsavklaringspenger kan ha vedtakssats lavere enn sats når linjen har dager før 12. oktober 2026") {
            val oppdragstidslinje =
                oppdragstidslinje(
                    kodeFagområde = "AAP",
                    linjer =
                        listOf(
                            linje(fom = 11.oktober(2026), tom = 31.oktober(2026), sats = 100, vedtakssats = 50, delytelseId = "1"),
                        ),
                )
            oppdragstidslinje.satser() skalVæreLik mapOf(11.oktober(2026) til 31.oktober(2026) to setOf(100))
        }

        test("Arbeidsavklaringspenger kan ikke ha vedtakssats lavere enn sats fra 12. oktober 2026") {
            val feil =
                assertThrows<UgyldigInnsendingException> {
                    oppdragstidslinje(
                        kodeFagområde = "AAP",
                        linjer =
                            listOf(
                                linje(fom = 12.oktober(2026), tom = 31.oktober(2026), sats = 100, vedtakssats = 50, delytelseId = "1"),
                            ),
                    )
                }
            feil.message shouldBe "oppdrags-linje-150 med delytelseId 1 har vedtakssats lave enn sats"
        }

        test("Dagpenger kan ikke ha vedtakssats lavere enn sats før 12. oktober 2026") {
            val feil =
                assertThrows<UgyldigInnsendingException> {
                    oppdragstidslinje(
                        kodeFagområde = "DP",
                        linjer =
                            listOf(
                                linje(fom = 11.oktober(2026), tom = 31.oktober(2026), sats = 100, vedtakssats = 50, delytelseId = "1"),
                            ),
                    )
                }
            feil.message shouldBe "oppdrags-linje-150 med delytelseId 1 har vedtakssats lave enn sats"
        }
    })
