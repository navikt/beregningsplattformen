package no.nav.utbetaling.beregning.trekk

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.dto.Fagomraade
import no.nav.utbetaling.beregning.trekk.dto.Fagomraader
import no.nav.utbetaling.beregning.trekk.dto.Periode
import no.nav.utbetaling.beregning.trekk.dto.Perioder
import no.nav.utbetaling.beregning.trekk.dto.Trekk

internal class TrekkValideringTest :
    FunSpec({
        val tidspunkt = LocalDateTime.of(2026, 12, 1, 12, 0)
        val periode =
            Periode(
                periodeFomDato = LocalDate.of(2026, 12, 1),
                sats = BigDecimal("100.000"),
                feilRegPeriode = "n",
                brukerIdPeriode = "test",
                tidsPktRegPeriode = tidspunkt,
            )
        val fagomraade =
            Fagomraade(
                kodeFagomraade = "AAP",
                feilRegFagomraade = "j",
                tidsPktRegFagomraade = tidspunkt,
            )
        val trekk =
            Trekk(
                trekkvedtakId = 42L,
                kodeTrekktype = "TEST",
                debitorId = "test",
                kodeTrekkAlternativ = "LOPm",
                belopSaldo = BigDecimal("200"),
                trekkstatus = "hvil",
                brukerId = "test",
                tidsPktReg = tidspunkt,
                perioder = Perioder(listOf(periode, periode.copy(periodeFomDato = periode.periodeFomDato.plusMonths(1), feilRegPeriode = "J"))),
                fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(kodeFagomraade = "PEN", feilRegFagomraade = "N"))),
            )

        test("normaliserer belopSaldo, trekkstatus, SatsType og alle feilreg-flagg") {
            trekk.valider() shouldBe
                ValidertTrekk(
                    trekk.copy(
                        belopSaldo = BigDecimal("200.00"),
                        kodeTrekkAlternativ = "LOPM",
                        trekkstatus = "HVIL",
                        perioder =
                            Perioder(
                                listOf(
                                    periode.copy(sats = BigDecimal("100.00"), feilRegPeriode = "N"),
                                    periode.copy(periodeFomDato = periode.periodeFomDato.plusMonths(1), sats = BigDecimal("100.00"), feilRegPeriode = "J"),
                                ),
                            ),
                        fagomraader =
                            Fagomraader(
                                listOf(
                                    fagomraade.copy(feilRegFagomraade = "J"),
                                    fagomraade.copy(kodeFagomraade = "PEN", feilRegFagomraade = "N"),
                                ),
                            ),
                    ),
                    SatsType.M,
                )
            trekk.perioder.periode
                .first()
                .feilRegPeriode shouldBe "n"
        }

        test("aksepterter manglende trekkstatus, belopSaldo og tomme perioder") {
            val grunnlag = trekk.copy(trekkstatus = null, belopSaldo = null, perioder = Perioder(), fagomraader = Fagomraader())

            grunnlag.valider() shouldBe ValidertTrekk(grunnlag.copy(trekkstatus = "LOPE", kodeTrekkAlternativ = "LOPM"), SatsType.M)
        }

        SatsType.entries.forEach { satstype ->
            test("accepts lowercase rate type $satstype") {
                trekk.copy(kodeTrekkAlternativ = "LOP${satstype.name.lowercase()}").valider().satstype shouldBe satstype
            }
        }

        listOf("   M", "\t\t\tM").forEach { alternativ ->
            test("avviser blank prefiks i ${alternativ.toCharArray().contentToString()}") {
                shouldThrow<IllegalArgumentException> { trekk.copy(kodeTrekkAlternativ = alternativ).valider() }
                    .message shouldBe "Prefikset i trekkalternativet mangler"
            }
        }

        listOf(
            periode,
            periode.copy(periodeTomDato = periode.periodeFomDato.plusDays(1), sats = BigDecimal("200.00")),
        ).forEachIndexed { index, duplikat ->
            test("avviser duplikate periode-startdatoer $index") {
                shouldThrow<IllegalArgumentException> {
                    trekk.copy(perioder = Perioder(listOf(periode, duplikat))).valider()
                }.message shouldBe "Flere trekkperioder har samme startdato"
            }
        }

        listOf(fagomraade, fagomraade.copy(feilRegFagomraade = "N")).forEachIndexed { index, duplikat ->
            test("avviser duplikate fagområder $index") {
                shouldThrow<IllegalArgumentException> {
                    trekk.copy(fagomraader = Fagomraader(listOf(fagomraade, duplikat))).valider()
                }.message shouldBe "Flere fagområder har samme kode"
            }
        }

        listOf(
            trekk.copy(trekkvedtakId = null),
            trekk.copy(kodeTrekktype = " "),
            trekk.copy(debitorId = " "),
            trekk.copy(brukerId = " "),
            trekk.copy(kodeTrekkAlternativ = ""),
            trekk.copy(kodeTrekkAlternativ = "LOPX"),
            trekk.copy(trekkstatus = "unknown"),
            trekk.copy(belopSaldo = BigDecimal("1.001")),
        ).forEachIndexed { index, ugyldigTrekk ->
            test("avviser ukjent feltverdi $index") {
                shouldThrow<IllegalArgumentException> { ugyldigTrekk.valider() }
            }
        }

        listOf(
            "sluttdato før startdato" to periode.copy(periodeTomDato = periode.periodeFomDato.minusDays(1)),
            "ukjent feilregistreringskode" to periode.copy(feilRegPeriode = "?"),
            "tom feilregistreringskode" to periode.copy(feilRegPeriode = " "),
            "tom periodebruker" to periode.copy(brukerIdPeriode = " "),
            "manglende sats" to periode.copy(sats = null),
            "sats med mer enn to desimaler" to periode.copy(sats = BigDecimal("1.001")),
        ).forEach { (beskrivelse, ugyldigPeriode) ->
            test("avviser periode med $beskrivelse") {
                shouldThrow<IllegalArgumentException> { trekk.copy(perioder = Perioder(listOf(ugyldigPeriode))).valider() }
            }
        }

        listOf(
            fagomraade.copy(kodeFagomraade = " "),
            fagomraade.copy(feilRegFagomraade = "?"),
            fagomraade.copy(feilRegFagomraade = " "),
        ).forEachIndexed { index, ugyldigFagomraade ->
            test("avviser ugyldig fagområde $index") {
                shouldThrow<IllegalArgumentException> { trekk.copy(fagomraader = Fagomraader(listOf(ugyldigFagomraade))).valider() }
            }
        }

        test("aksepterer en periode som slutter på startdatoen") {
            val sammeDag = periode.copy(periodeTomDato = periode.periodeFomDato)

            trekk
                .copy(perioder = Perioder(listOf(sammeDag)))
                .valider()
                .trekk.perioder.periode
                .single()
                .periodeTomDato shouldBe periode.periodeFomDato
        }

        test("avviser ugyldig periode etter en gyldig periode") {
            val ugyldigPeriode =
                periode.copy(
                    periodeFomDato = periode.periodeFomDato.plusMonths(1),
                    feilRegPeriode = "?",
                )

            shouldThrow<IllegalArgumentException> {
                trekk.copy(perioder = Perioder(listOf(periode, ugyldigPeriode))).valider()
            }.message shouldBe "Ugyldig feilregistreringskode for periode"
        }

        test("avviser ugyldig fagområde etter et gyldig fagområde") {
            val ugyldigFagomraade = fagomraade.copy(kodeFagomraade = "PEN", feilRegFagomraade = "?")

            shouldThrow<IllegalArgumentException> {
                trekk.copy(fagomraader = Fagomraader(listOf(fagomraade, ugyldigFagomraade))).valider()
            }.message shouldBe "Ugyldig feilregistreringskode for fagområde"
        }
    })
