package libs.oppdrag.intern

import io.kotest.core.spec.style.FunSpec
import libs.domene.identifikator.Personidentifikator
import libs.oppdrag.FagsystemId
import libs.oppdrag.Oppdragstidslinje
import libs.oppdrag.hjelpefunksjoner.linje
import libs.oppdrag.hjelpefunksjoner.oppdragstidslinje
import libs.oppdrag.hjelpefunksjoner.perPeriode
import libs.oppdrag.hjelpefunksjoner.skalVæreLik
import libs.tid.februar
import libs.tid.januar
import libs.tid.til

class GjelderIdTest :
    FunSpec({

        test("Personen oppdraget gjelder med identbytte i løpet av oppdraget") {
            val innsending1 =
                oppdragstidslinje(
                    fagsystemId = "1",
                    oppdragGjelderId = "12345678901",
                    oppdragGjelderFom = 1.januar,
                    linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1")),
                )

            innsending1.gjelder() skalVæreLik
                mapOf(
                    1.januar til 31.januar to setOf(Personidentifikator("12345678901")),
                )

            val innsending2 =
                oppdragstidslinje(
                    fagsystemId = "1",
                    oppdragGjelderId = "92345678901",
                    oppdragGjelderFom = 10.februar,
                    linjer = listOf(linje(fom = 1.februar, tom = 29.februar, delytelseId = "2", refDelytelseId = "1")),
                )

            innsending2.gjelder() skalVæreLik
                mapOf(
                    1.februar til 9.februar to setOf(null),
                    10.februar til 29.februar to setOf(Personidentifikator("92345678901")),
                )

            val resultat = innsending1 + innsending2

            resultat.gjelder() skalVæreLik
                mapOf(
                    1.januar til 31.januar to setOf(Personidentifikator("12345678901")),
                    1.februar til 9.februar to setOf(Personidentifikator("12345678901")),
                    10.februar til 29.februar to setOf(Personidentifikator("92345678901")),
                )
        }

        test("Personen oppdraget gjelder er isolert per fagomåde + fagsystemId") {
            val innsendingPåFagsystemId1 =
                oppdragstidslinje(
                    fagsystemId = "1",
                    oppdragGjelderId = "11111111111",
                    oppdragGjelderFom = 1.januar,
                    linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1")),
                )

            val innsendingPåFagsystemId2 =
                oppdragstidslinje(
                    fagsystemId = "2",
                    oppdragGjelderId = "22222222222",
                    oppdragGjelderFom = 16.januar,
                    linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1")),
                )

            val resultat = innsendingPåFagsystemId1 + innsendingPåFagsystemId2

            resultat.fagsystemIdTilGjelderId() skalVæreLik
                mapOf(
                    1.januar til 15.januar to
                        setOf(
                            FagsystemId("1") to Personidentifikator("11111111111"),
                            FagsystemId("2") to null,
                        ),
                    16.januar til 31.januar to
                        setOf(
                            FagsystemId("1") to Personidentifikator("11111111111"),
                            FagsystemId("2") to Personidentifikator("22222222222"),
                        ),
                )
        }
    })

private fun Oppdragstidslinje.gjelder() = perPeriode { it.gjelder?.opplysning }

private fun Oppdragstidslinje.fagsystemIdTilGjelderId() = perPeriode { it.fagsystemId to it.gjelder?.opplysning }
