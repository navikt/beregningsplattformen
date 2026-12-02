package libs.oppdrag.intern

import java.util.UUID

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import libs.oppdrag.BehandlendeEnhet
import libs.oppdrag.Bostedsenhet
import libs.oppdrag.Oppdragstidslinje
import libs.oppdrag.hjelpefunksjoner.linje
import libs.oppdrag.hjelpefunksjoner.oppdragstidslinje
import libs.oppdrag.hjelpefunksjoner.perPeriode
import libs.oppdrag.hjelpefunksjoner.skalVæreLik
import libs.oppdrag.xml.OppdragsEnhet120
import libs.tid.februar
import libs.tid.januar
import libs.tid.til
import org.junit.jupiter.api.assertThrows

internal class EnhetTest :
    FunSpec({
        test("Behandlende enhet og bostedsenhet er satt") {
            val oppdragstidslinje =
                oppdragstidslinje(
                    linjer =
                        listOf(
                            linje(
                                delytelseId = "1",
                                fom = 1.januar(2024),
                                tom = 31.januar(2024),
                            ),
                        ),
                    enheter =
                        listOf(
                            OppdragsEnhet120(
                                typeEnhet = "BOS",
                                enhet = "1234",
                                datoEnhetFom = 1.januar(2024),
                            ),
                            OppdragsEnhet120(
                                typeEnhet = "BEH",
                                enhet = "4567",
                                datoEnhetFom = 1.januar(2024),
                            ),
                        ),
                )

            oppdragstidslinje.enheter() skalVæreLik
                mapOf(
                    1.januar(2024) til 31.januar(2024) to
                        setOf(
                            Bostedsenhet("1234") to BehandlendeEnhet("4567"),
                        ),
                )
        }

        test("Flere behandlende enheter og bostedsenheter er satt til forskjellige tidspunkt") {
            val oppdragstidslinje =
                oppdragstidslinje(
                    linjer =
                        listOf(
                            linje(
                                delytelseId = "1",
                                fom = 1.januar(2024),
                                tom = 31.januar(2024),
                            ),
                        ),
                    enheter =
                        listOf(
                            OppdragsEnhet120(
                                typeEnhet = "BOS",
                                enhet = "1234",
                                datoEnhetFom = 1.januar(2024),
                            ),
                            OppdragsEnhet120(
                                typeEnhet = "BOS",
                                enhet = "4321",
                                datoEnhetFom = 10.januar(2024),
                            ),
                            OppdragsEnhet120(
                                typeEnhet = "BEH",
                                enhet = "4567",
                                datoEnhetFom = 1.januar(2024),
                            ),
                            OppdragsEnhet120(
                                typeEnhet = "BEH",
                                enhet = "7654",
                                datoEnhetFom = 31.januar(2024),
                            ),
                        ),
                )

            oppdragstidslinje.enheter() skalVæreLik
                mapOf(
                    1.januar(2024) til 9.januar(2024) to
                        setOf(
                            Bostedsenhet("1234") to BehandlendeEnhet("4567"),
                        ),
                    10.januar(2024) til 30.januar(2024) to
                        setOf(
                            Bostedsenhet("4321") to BehandlendeEnhet("4567"),
                        ),
                    31.januar(2024) til 31.januar(2024) to
                        setOf(
                            Bostedsenhet("4321") to BehandlendeEnhet("7654"),
                        ),
                )
        }

        test("Feiler om man opplyser om enhet senere enn linjene i oppdraget") {
            val feil =
                assertThrows<IllegalArgumentException> {
                    oppdragstidslinje(
                        linjer =
                            listOf(
                                linje(
                                    delytelseId = "1",
                                    fom = 10.januar,
                                    tom = 31.januar,
                                ),
                            ),
                        enheter = listOf(OppdragsEnhet120(typeEnhet = "BOS", enhet = "1234", datoEnhetFom = 1.februar)),
                    )
                }

            feil.message shouldBe "Oppgitt BOS-enhet fra og med Fra og med 01-02-2024, men siste linje slutter 2024-01-31."
        }

        test("Fjerne behandlende enhet hvis man setter den til null") {
            val fagsystemId = "${UUID.randomUUID()}"

            val førsteInnsending =
                oppdragstidslinje(
                    fagsystemId = fagsystemId,
                    linjer =
                        listOf(
                            linje(
                                delytelseId = "1",
                                fom = 1.januar,
                                tom = 31.januar,
                            ),
                        ),
                    enheter =
                        listOf(
                            OppdragsEnhet120(typeEnhet = "BOS", enhet = "1234", datoEnhetFom = 1.januar),
                            OppdragsEnhet120(typeEnhet = "BEH", enhet = "4567", datoEnhetFom = 1.januar),
                        ),
                )

            førsteInnsending.enheter() skalVæreLik
                mapOf(
                    1.januar til 31.januar to
                        setOf(
                            Bostedsenhet("1234") to BehandlendeEnhet("4567"),
                        ),
                )

            val andreInnsending =
                oppdragstidslinje(
                    fagsystemId = fagsystemId,
                    linjer =
                        listOf(
                            linje(
                                delytelseId = "1",
                                fom = 1.januar,
                                tom = 31.januar,
                            ),
                        ),
                    enheter =
                        listOf(
                            OppdragsEnhet120(typeEnhet = "BEH", enhet = null, datoEnhetFom = 1.januar),
                        ),
                )

            val resultat = førsteInnsending + andreInnsending

            resultat.enheter() skalVæreLik
                mapOf(
                    1.januar til 31.januar to
                        setOf(
                            Bostedsenhet("1234") to null,
                        ),
                )
        }
    })

private fun Oppdragstidslinje.enheter() = perPeriode { it.bostedsenhet?.opplysning to it.behandlendeEnhet?.opplysning }
