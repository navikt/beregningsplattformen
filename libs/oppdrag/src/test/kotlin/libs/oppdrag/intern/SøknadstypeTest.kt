package libs.oppdrag.intern

import java.util.UUID

import io.kotest.core.spec.style.FunSpec
import libs.oppdrag.Oppdragstidslinje
import libs.oppdrag.Søknadstype
import libs.oppdrag.hjelpefunksjoner.linje
import libs.oppdrag.hjelpefunksjoner.oppdragstidslinje
import libs.oppdrag.hjelpefunksjoner.perPeriode
import libs.oppdrag.hjelpefunksjoner.skalVæreLik
import libs.tid.januar
import libs.tid.til

class SøknadstypeTest :
    FunSpec({
        test("typeSoknad mappes fra linjen") {
            val innsending =
                oppdragstidslinje(linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1", typeSoknad = "U")))

            innsending.søknadstype() skalVæreLik mapOf(1.januar til 31.januar to setOf(Søknadstype("U")))
        }

        test("typeSoknad videreføres ikke, men beholdes på linjen der den er satt") {
            val fagsystemId = "${UUID.randomUUID()}"
            val innsending1 =
                oppdragstidslinje(fagsystemId = fagsystemId, linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1", typeSoknad = "U")))
            val innsending2 =
                oppdragstidslinje(fagsystemId = fagsystemId, linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "2", refDelytelseId = "1")))

            val resultat = innsending1 + innsending2

            resultat.søknadstype() skalVæreLik mapOf(1.januar til 31.januar to setOf(Søknadstype("U")))
        }

        test("Ingen typeSoknad gir null") {
            val innsending = oppdragstidslinje(linjer = listOf(linje(fom = 1.januar, tom = 31.januar, delytelseId = "1")))
            innsending.søknadstype() skalVæreLik mapOf(1.januar til 31.januar to setOf(null))
        }
    })

private fun Oppdragstidslinje.søknadstype() = perPeriode { it.søknadstype?.opplysning }
