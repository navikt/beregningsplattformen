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

        test("normalizes amounts, status, rate type and all registration flags") {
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

        test("accepts missing status, balance and empty collections") {
            val grunnlag = trekk.copy(trekkstatus = null, belopSaldo = null, perioder = Perioder(), fagomraader = Fagomraader())

            grunnlag.valider() shouldBe ValidertTrekk(grunnlag.copy(trekkstatus = "LOPE", kodeTrekkAlternativ = "LOPM"), SatsType.M)
        }

        SatsType.entries.forEach { satstype ->
            test("accepts lowercase rate type $satstype") {
                trekk.copy(kodeTrekkAlternativ = "LOP${satstype.name.lowercase()}").valider().satstype shouldBe satstype
            }
        }

        listOf("   M", "\t\t\tM").forEach { alternativ ->
            test("rejects a blank prefix in ${alternativ.toCharArray().contentToString()}") {
                shouldThrow<IllegalArgumentException> { trekk.copy(kodeTrekkAlternativ = alternativ).valider() }
                    .message shouldBe "Prefikset i trekkalternativet mangler"
            }
        }

        test("preserves a nonblank prefix containing spaces") {
            trekk
                .copy(kodeTrekkAlternativ = "  Am")
                .valider()
                .trekk.kodeTrekkAlternativ shouldBe "  AM"
        }

        listOf(
            periode,
            periode.copy(periodeTomDato = periode.periodeFomDato.plusDays(1), sats = BigDecimal("200.00")),
        ).forEachIndexed { index, duplikat ->
            test("rejects duplicate period start dates $index") {
                shouldThrow<IllegalArgumentException> {
                    trekk.copy(perioder = Perioder(listOf(periode, duplikat))).valider()
                }.message shouldBe "Flere trekkperioder har samme startdato"
            }
        }

        listOf(fagomraade, fagomraade.copy(feilRegFagomraade = "N")).forEachIndexed { index, duplikat ->
            test("rejects duplicate fagomraade codes $index") {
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
            test("rejects invalid decision field $index") {
                shouldThrow<IllegalArgumentException> { ugyldigTrekk.valider() }
            }
        }

        listOf(
            periode.copy(periodeTomDato = periode.periodeFomDato.minusDays(1)),
            periode.copy(feilRegPeriode = "?"),
            periode.copy(feilRegPeriode = " "),
            periode.copy(brukerIdPeriode = " "),
            periode.copy(sats = null),
            periode.copy(sats = BigDecimal("1.001")),
        ).forEachIndexed { index, ugyldigPeriode ->
            test("rejects invalid period $index") {
                shouldThrow<IllegalArgumentException> { trekk.copy(perioder = Perioder(listOf(ugyldigPeriode))).valider() }
            }
        }

        listOf(
            fagomraade.copy(kodeFagomraade = " "),
            fagomraade.copy(feilRegFagomraade = "?"),
            fagomraade.copy(feilRegFagomraade = " "),
        ).forEachIndexed { index, ugyldigFagomraade ->
            test("rejects invalid fagomraade $index") {
                shouldThrow<IllegalArgumentException> { trekk.copy(fagomraader = Fagomraader(listOf(ugyldigFagomraade))).valider() }
            }
        }

        test("accepts a period ending on its start date") {
            val sammeDag = periode.copy(periodeTomDato = periode.periodeFomDato)

            trekk
                .copy(perioder = Perioder(listOf(sammeDag)))
                .valider()
                .trekk.perioder.periode
                .single()
                .periodeTomDato shouldBe periode.periodeFomDato
        }
    })
