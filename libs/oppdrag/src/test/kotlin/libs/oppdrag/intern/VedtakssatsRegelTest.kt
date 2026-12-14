package libs.oppdrag.intern

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.oppdrag.hjelpefunksjoner.linje
import libs.oppdrag.hjelpefunksjoner.oppdrag110
import libs.oppdrag.intern.validering.Validator
import libs.oppdrag.intern.validering.Valideringsutfall.Advarsel
import libs.oppdrag.intern.validering.Valideringsutfall.Feil
import libs.oppdrag.xml.TfradragTillegg.F
import libs.tid.januar
import libs.tid.oktober

class VedtakssatsRegelTest :
    FunSpec({

        test("Arbeidsavklaringspenger må sette vedtakssats") {
            Validator.valider(
                oppdrag110(
                    kodeFagområde = "AAP",
                    linjer = listOf(linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = null, delytelseId = "1")),
                ),
            ) shouldBe listOf(Feil("oppdrags-linje-150 med delytelseId 1 mangler vedtakssats157. Det må settes for fagområde AAP"))
        }

        test("Dagpenger må sette vedtakssats") {
            Validator.valider(
                oppdrag110(
                    kodeFagområde = "DP",
                    linjer = listOf(linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = null, delytelseId = "1")),
                ),
            ) shouldBe listOf(Feil("oppdrags-linje-150 med delytelseId 1 mangler vedtakssats157. Det må settes for fagområde DP"))
        }

        test("Andre ytelser kan ikke sette vedtakssats") {
            Validator.valider(
                oppdrag110(
                    kodeFagområde = "IKKE_AAP_ELLER_DP",
                    linjer = listOf(linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = 100, delytelseId = "1")),
                ),
            ) shouldBe listOf(Feil("oppdrags-linje-150 med delytelseId 1 har vedtakssats157. Det kan ikke settes for fagområde IKKE_AAP_ELLER_DP"))
        }

        test("Vedtakssats kan ikke settes i kombinasjon med fradrag") {
            Validator.valider(
                oppdrag110(
                    kodeFagområde = "AAP",
                    linjer = listOf(linje(fom = 1.januar, tom = 31.januar, sats = 100, vedtakssats = 100, fradragTillegg = F, delytelseId = "1")),
                ),
            ) shouldBe listOf(Feil("oppdrags-linje-150 med delytelseId 1 har vedtakssats og fradrag. Dette kan ikke kombineres"))
        }

        test("Negativ vedtakssats") {
            Validator.valider(
                oppdrag110(
                    kodeFagområde = "AAP",
                    linjer = listOf(linje(fom = 12.oktober(2026), tom = 31.oktober(2026), sats = 100, vedtakssats = -100, delytelseId = "1")),
                ),
            ) shouldBe
                listOf(
                    Feil("oppdrags-linje-150 med delytelseId 1 har negativ vedtakssats"),
                    Feil("oppdrags-linje-150 med delytelseId 1 har vedtakssats lavere enn sats"),
                )
        }

        test("Arbeidsavklaringspenger med dager før 12. oktober 2026 gir advarsel når vedtakssats er lavere enn sats") {
            Validator.valider(
                oppdrag110(
                    kodeFagområde = "AAP",
                    linjer = listOf(linje(fom = 11.oktober(2026), tom = 31.oktober(2026), sats = 100, vedtakssats = 50, delytelseId = "1")),
                ),
            ) shouldBe listOf(Advarsel("oppdrags-linje-150 med delytelseId 1 har vedtakssats lavere enn sats"))
        }

        test("Arbeidsavklaringspenger fra 12. oktober 2026 gir feil når vedtakssats er lavere enn sats") {
            Validator.valider(
                oppdrag110(
                    kodeFagområde = "AAP",
                    linjer = listOf(linje(fom = 12.oktober(2026), tom = 31.oktober(2026), sats = 100, vedtakssats = 50, delytelseId = "1")),
                ),
            ) shouldBe listOf(Feil("oppdrags-linje-150 med delytelseId 1 har vedtakssats lavere enn sats"))
        }

        test("Dagpenger før 12. oktober 2026 gir feil når vedtakssats er lavere enn sats") {
            Validator.valider(
                oppdrag110(
                    kodeFagområde = "DP",
                    linjer = listOf(linje(fom = 11.oktober(2026), tom = 31.oktober(2026), sats = 100, vedtakssats = 50, delytelseId = "1")),
                ),
            ) shouldBe listOf(Feil("oppdrags-linje-150 med delytelseId 1 har vedtakssats lavere enn sats"))
        }
    })
