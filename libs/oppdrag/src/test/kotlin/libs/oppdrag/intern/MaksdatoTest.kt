package libs.oppdrag.intern

import java.util.UUID

import io.kotest.core.spec.style.FunSpec
import libs.oppdrag.Oppdragstidslinje
import libs.oppdrag.hjelpefunksjoner.linje
import libs.oppdrag.hjelpefunksjoner.oppdragstidslinje
import libs.oppdrag.hjelpefunksjoner.perPeriode
import libs.oppdrag.hjelpefunksjoner.skalVæreLik
import libs.tid.desember
import libs.tid.februar
import libs.tid.januar
import libs.tid.juni
import libs.tid.til

class MaksdatoTest :
    FunSpec({
        test("Maksdato gjelder fra og med datoFom i refusjonsinfo") {
            val innsending =
                oppdragstidslinje(
                    linjer =
                        listOf(
                            linje(
                                fom = 1.januar,
                                tom = 31.januar,
                                delytelseId = "1",
                                refusjonMaksDato = 31.desember,
                                refusjonDatoFom = 10.januar,
                            ),
                        ),
                )

            innsending.maksdato() skalVæreLik
                mapOf(
                    1.januar til 9.januar to setOf(null),
                    10.januar til 31.januar to setOf(31.desember),
                )
        }

        test("Ingen maksdato gir null") {
            val innsending = oppdragstidslinje(linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1")))

            innsending.maksdato() skalVæreLik mapOf(1.januar til 31.januar to setOf(null))
        }

        test("Maksdato videreføres når en senere innsending ikke nevner den") {
            val fagsystemId = "${UUID.randomUUID()}"
            val innsending1 =
                oppdragstidslinje(fagsystemId = fagsystemId, linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1", refusjonMaksDato = 31.desember)))
            val innsending2 =
                oppdragstidslinje(fagsystemId = fagsystemId, linjer = listOf(linje(fom = 1.februar, tom = 28.februar, delytelseId = "2", refDelytelseId = "1")))

            val resultat = innsending1 + innsending2

            resultat.maksdato() skalVæreLik
                mapOf(
                    1.januar til 31.januar to setOf(31.desember),
                    1.februar til 28.februar to setOf(31.desember),
                )
        }

        test("Eksplisitt maksdato i senere innsending vinner over videreført") {
            val fagsystemId = "${UUID.randomUUID()}"
            val innsending1 =
                oppdragstidslinje(fagsystemId = fagsystemId, linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1", refusjonMaksDato = 31.desember)))
            val innsending2 =
                oppdragstidslinje(
                    fagsystemId = fagsystemId,
                    linjer = listOf(linje(fom = 1.februar, tom = 28.februar, delytelseId = "2", refDelytelseId = "1", refusjonMaksDato = 30.juni)),
                )

            val resultat = innsending1 + innsending2

            resultat.maksdato() skalVæreLik
                mapOf(
                    1.januar til 31.januar to setOf(31.desember),
                    1.februar til 28.februar to setOf(30.juni),
                )
        }
    })

private fun Oppdragstidslinje.maksdato() = perPeriode { it.maksdato?.opplysning }
