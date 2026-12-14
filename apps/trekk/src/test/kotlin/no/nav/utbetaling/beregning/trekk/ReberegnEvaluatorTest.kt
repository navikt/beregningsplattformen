package no.nav.utbetaling.beregning.trekk

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.TrekkFagomraade
import no.nav.utbetaling.beregning.trekk.domain.Trekkperiode
import no.nav.utbetaling.beregning.trekk.domain.Trekkstatus
import no.nav.utbetaling.beregning.trekk.domain.Trekkvedtak
import no.nav.utbetaling.beregning.trekk.dto.Fagomraader
import no.nav.utbetaling.beregning.trekk.dto.Perioder
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekk

internal class ReberegnEvaluatorTest :
    FunSpec({
        val tidspunkt = LocalDateTime.of(2026, 12, 1, 12, 0)
        val startdato = LocalDate.of(2026, 12, 1)
        val sluttdato = LocalDate.of(2026, 12, 31)
        val periode =
            Trekkperiode(
                trekkvedtakId = 42L,
                datoFom = startdato,
                datoTom = sluttdato,
                sats = BigDecimal("100.00"),
                satstype = SatsType.M,
                bruker = "test",
                tidspktReg = tidspunkt,
            )
        val fagomraade =
            TrekkFagomraade(
                trekkvedtakId = 42L,
                fagomraadeKode = "AAP",
                tidspktReg = tidspunkt,
            )
        val eksisterende =
            Trekkvedtak(
                eksternTrekkId = 42L,
                trekktypeKode = "TEST",
                kodeTrekkAlternativ = "LOPM",
                belopSaldo = BigDecimal("200.00"),
                gyldigTom = sluttdato,
                ansvarligEnhet = "test",
                debitorId = "test",
                trekkstatus = Trekkstatus.LOPE,
                trekkperioder = listOf(periode, periode.copy(datoFom = startdato.plusMonths(1), datoTom = null)),
                fagomraader = listOf(fagomraade, fagomraade.copy(fagomraadeKode = "PEN")),
                bruker = "test",
                tidspktReg = tidspunkt,
            )
        val trekk = eksisterende.toTrekk()
        val mottattPeriode = trekk.perioder.periode.first()
        val mottattFagomraade = trekk.fagomraader.fagomraade.first()

        context("erReberegningKvalifisert med Trekkvedtak") {
            test("kvalifiserer et endret trekk") {
                ReberegnEvaluator.erReberegningKvalifisert(
                    eksisterende,
                    trekk.copy(belopSaldo = BigDecimal("199.99")),
                ) shouldBe true
            }

            test("bruker validert satstype ved kvalifisering") {
                ReberegnEvaluator.erReberegningKvalifisert(
                    eksisterende,
                    trekk.copy(kodeTrekkAlternativ = "LOPp"),
                ) shouldBe true
            }

            listOf(Trekkstatus.LOPE, Trekkstatus.HVIL).forEach { status ->
                test("tolker manglende status som LOPE når lagret status er $status") {
                    ReberegnEvaluator.erReberegningKvalifisert(
                        eksisterende.copy(trekkstatus = status),
                        trekk.copy(trekkstatus = null),
                    ) shouldBe (status != Trekkstatus.LOPE)
                }
            }

            listOf(
                "manglende trekk-ID" to trekk.copy(trekkvedtakId = null),
                "ukjent status" to trekk.copy(trekkstatus = "UKJENT"),
                "ukjent satstype" to trekk.copy(kodeTrekkAlternativ = "LOPX"),
                "manglende sats" to trekk.copy(perioder = Perioder(listOf(mottattPeriode.copy(sats = null)))),
                "ugyldig periodeFeilregflagg" to trekk.copy(perioder = Perioder(listOf(mottattPeriode.copy(feilRegPeriode = "?")))),
                "duplikate perioder" to trekk.copy(perioder = Perioder(listOf(mottattPeriode, mottattPeriode))),
                "duplikate fagområder" to trekk.copy(fagomraader = Fagomraader(listOf(mottattFagomraade, mottattFagomraade))),
            ).forEach { (beskrivelse, ugyldig) ->
                test("avviser $beskrivelse selv om saldoendringen ville kvalifisert") {
                    shouldThrow<IllegalArgumentException> {
                        ReberegnEvaluator.erReberegningKvalifisert(
                            eksisterende,
                            ugyldig.copy(belopSaldo = BigDecimal("1.00")),
                        )
                    }
                }
            }

            listOf(
                "trekktype" to trekk.copy(kodeTrekktype = "ABCD"),
                "trekkalternativets prefiks" to trekk.copy(kodeTrekkAlternativ = "XYZM"),
                "kreditor-ID" to trekk.copy(kreditorIdTss = "nyTssId"),
                "kreditors trekk-ID" to trekk.copy(kreditorTrekkId = "nyKredTrekkId"),
                "kreditorreferanse" to trekk.copy(kreditorRef = "nyKredRef"),
                "KID" to trekk.copy(kreditorKid = "nyKredKid"),
                "debitor-ID" to trekk.copy(debitorId = "nyDebitorId"),
                "trukket saldo" to trekk.copy(belopSaldoTrukket = BigDecimal.TEN),
                "prioritetsdato" to trekk.copy(datoPriFom = startdato),
                "ansvarlig enhet" to trekk.copy(enhet = "nyEnhet"),
                "kilde" to trekk.copy(kilde = "nyKilde"),
                "bruker" to trekk.copy(brukerId = "nyBrukerId"),
                "registreringstidspunkt" to trekk.copy(tidsPktReg = tidspunkt.plusDays(1)),
            ).forEach { (felt, mottatt) ->
                test("ignorerer endret $felt") {
                    ReberegnEvaluator.erReberegningKvalifisert(eksisterende, mottatt) shouldBe false
                }
            }
        }

        context("erSaldoEndret") {
            listOf(
                Triple(BigDecimal("200.00"), BigDecimal("200.00"), false),
                Triple(BigDecimal("200"), BigDecimal("200.000"), false),
                Triple(BigDecimal("200.000"), BigDecimal("200"), false),
                Triple(BigDecimal("2E+2"), BigDecimal("200.00"), false),
                Triple(BigDecimal("200.00"), BigDecimal("200.01"), true),
                Triple(BigDecimal("200.00"), BigDecimal("199.99"), true),
            ).forEach { (lagretSaldo, mottattSaldo, forventet) ->
                test("sammenligner saldo $lagretSaldo med $mottattSaldo") {
                    ReberegnEvaluator.erReberegningKvalifisert(
                        eksisterende.copy(belopSaldo = lagretSaldo),
                        trekk.copy(belopSaldo = mottattSaldo),
                    ) shouldBe forventet
                }
            }
        }

        context("erGyldigTomEndret") {
            listOf(null, sluttdato, sluttdato.plusDays(1)).forEach { lagretDato ->
                listOf(null, sluttdato, sluttdato.plusDays(1)).forEach { mottattDato ->
                    test("sammenligner gyldig tom-dato $lagretDato med $mottattDato") {
                        ReberegnEvaluator.erReberegningKvalifisert(
                            eksisterende.copy(gyldigTom = lagretDato),
                            trekk.copy(datoGyldigTom = mottattDato),
                        ) shouldBe (lagretDato != mottattDato)
                    }
                }
            }
        }

        context("erTrekkstatusEndret") {
            Trekkstatus.entries.forEach { lagretStatus ->
                Trekkstatus.entries.forEach { mottattStatus ->
                    test("sammenligner status $lagretStatus med $mottattStatus") {
                        ReberegnEvaluator.erReberegningKvalifisert(
                            eksisterende.copy(trekkstatus = lagretStatus),
                            trekk.copy(trekkstatus = mottattStatus.name),
                        ) shouldBe (lagretStatus != mottattStatus)
                    }
                }
            }
        }

        context("erTrekkperiodeEndret") {
            listOf(
                "ny periode" to (trekk.perioder.periode + mottattPeriode.copy(periodeFomDato = startdato.minusMonths(1))),
                "fjernet periode" to trekk.perioder.periode.drop(1),
                "endret startdato" to (listOf(mottattPeriode.copy(periodeFomDato = startdato.plusDays(1))) + trekk.perioder.periode.drop(1)),
                "endret sluttdato" to (listOf(mottattPeriode.copy(periodeTomDato = sluttdato.minusDays(1))) + trekk.perioder.periode.drop(1)),
                "lukket til åpen" to (listOf(mottattPeriode.copy(periodeTomDato = null)) + trekk.perioder.periode.drop(1)),
                "åpen til lukket" to (
                        trekk.perioder.periode.dropLast(1) +
                                trekk.perioder.periode
                                    .last()
                                    .copy(periodeTomDato = sluttdato.plusMonths(1))
                        ),
                "periode på én dag" to (listOf(mottattPeriode.copy(periodeTomDato = startdato)) + trekk.perioder.periode.drop(1)),
                "feilregistrert eksisterende periode" to (listOf(mottattPeriode.copy(feilRegPeriode = "J")) + trekk.perioder.periode.drop(1)),
                "alle perioder feilregistrert" to trekk.perioder.periode.map { it.copy(feilRegPeriode = "J") },
                "endret sats i første periode" to (listOf(mottattPeriode.copy(sats = BigDecimal("100.01"))) + trekk.perioder.periode.drop(1)),
                "endret sats i siste periode" to (
                        trekk.perioder.periode.dropLast(1) +
                                trekk.perioder.periode
                                    .last()
                                    .copy(sats = BigDecimal("99.99"))
                        ),
            ).forEach { (beskrivelse, perioder) ->
                test("kvalifiserer ved $beskrivelse") {
                    ReberegnEvaluator.erReberegningKvalifisert(
                        eksisterende,
                        trekk.copy(perioder = Perioder(perioder)),
                    ) shouldBe true
                }
            }

            listOf(BigDecimal("100"), BigDecimal("100.0"), BigDecimal("100.000")).forEach { sats ->
                test("ignorerer desimalskala for sats $sats") {
                    ReberegnEvaluator.erReberegningKvalifisert(
                        eksisterende,
                        trekk.copy(perioder = Perioder(trekk.perioder.periode.map { it.copy(sats = sats) })),
                    ) shouldBe false
                }
            }

            SatsType.entries.forEach { lagretType ->
                SatsType.entries.forEach { mottattType ->
                    test("sammenligner satstype $lagretType med $mottattType") {
                        ReberegnEvaluator.erReberegningKvalifisert(
                            eksisterende.copy(trekkperioder = eksisterende.trekkperioder.map { it.copy(satstype = lagretType) }),
                            trekk.copy(kodeTrekkAlternativ = "LOP${mottattType.name}"),
                        ) shouldBe (lagretType != mottattType)
                    }
                }
            }

            test("ignorerer nye feilregistrerte perioder med andre datoer og annen sats") {
                val feilregistrert =
                    mottattPeriode.copy(
                        periodeFomDato = startdato.minusMonths(1),
                        periodeTomDato = startdato.minusDays(1),
                        sats = BigDecimal("999.00"),
                        feilRegPeriode = "J",
                    )
                ReberegnEvaluator.erReberegningKvalifisert(
                    eksisterende,
                    trekk.copy(perioder = Perioder(trekk.perioder.periode + feilregistrert)),
                ) shouldBe false
            }

            test("kvalifiserer ikke når ingen perioder er lagret og alle mottatte er feilregistrert") {
                ReberegnEvaluator.erReberegningKvalifisert(
                    eksisterende.copy(trekkperioder = emptyList()),
                    trekk.copy(perioder = Perioder(trekk.perioder.periode.map { it.copy(feilRegPeriode = "J") })),
                ) shouldBe false
            }

            listOf(
                "bruker" to mottattPeriode.copy(brukerIdPeriode = "ny"),
                "nyere registreringstidspunkt" to mottattPeriode.copy(tidsPktRegPeriode = tidspunkt.plusDays(1)),
                "eldre registreringstidspunkt" to mottattPeriode.copy(tidsPktRegPeriode = tidspunkt.minusDays(1)),
            ).forEach { (felt, endretPeriode) ->
                test("ignorerer endret $felt på perioden") {
                    ReberegnEvaluator.erReberegningKvalifisert(
                        eksisterende,
                        trekk.copy(perioder = Perioder(listOf(endretPeriode) + trekk.perioder.periode.drop(1))),
                    ) shouldBe false
                }
            }
        }

        context("erFagomraaderEndret") {
            test("kvalifiserer når det første fagområdet legges til") {
                ReberegnEvaluator.erReberegningKvalifisert(
                    eksisterende.copy(fagomraader = emptyList()),
                    trekk.copy(fagomraader = Fagomraader(listOf(mottattFagomraade))),
                ) shouldBe true
            }
            test("kvalifiserer når et fagområde fjernes") {
                ReberegnEvaluator.erReberegningKvalifisert(
                    eksisterende.copy(fagomraader = listOf(eksisterende.fagomraader.first())),
                    trekk.copy(fagomraader = Fagomraader(emptyList())),
                ) shouldBe true
            }

            listOf(
                "nytt fagområde" to (trekk.fagomraader.fagomraade + mottattFagomraade.copy(kodeFagomraade = "UFOR")),
                "fjernet fagområde" to trekk.fagomraader.fagomraade.drop(1),
                "alle fagområder fjernet" to emptyList(),
                "byttet fagområde med uendret antall" to (listOf(mottattFagomraade.copy(kodeFagomraade = "UFOR")) + trekk.fagomraader.fagomraade.drop(1)),
                "feilregistrert eksisterende fagområde" to (listOf(mottattFagomraade.copy(feilRegFagomraade = "J")) + trekk.fagomraader.fagomraade.drop(1)),
                "alle fagområder feilregistrert" to trekk.fagomraader.fagomraade.map { it.copy(feilRegFagomraade = "J") },
            ).forEach { (beskrivelse, fagomraader) ->
                test("kvalifiserer ved $beskrivelse") {
                    ReberegnEvaluator.erReberegningKvalifisert(
                        eksisterende,
                        trekk.copy(fagomraader = Fagomraader(fagomraader)),
                    ) shouldBe true
                }
            }

            test("ignorerer nye feilregistrerte fagområder") {
                ReberegnEvaluator.erReberegningKvalifisert(
                    eksisterende,
                    trekk.copy(
                        fagomraader =
                            Fagomraader(
                                trekk.fagomraader.fagomraade +
                                        mottattFagomraade.copy(kodeFagomraade = "ABCD", feilRegFagomraade = "J"),
                            ),
                    ),
                ) shouldBe false
            }

            test("kvalifiserer ikke når ingen fagområder er lagret og alle mottatte er feilregistrert") {
                ReberegnEvaluator.erReberegningKvalifisert(
                    eksisterende.copy(fagomraader = emptyList()),
                    trekk.copy(fagomraader = Fagomraader(trekk.fagomraader.fagomraade.map { it.copy(feilRegFagomraade = "J") })),
                ) shouldBe false
            }

            listOf(tidspunkt.minusDays(1), tidspunkt.plusDays(1)).forEach { endretTidspunkt ->
                test("ignorerer endret registreringstidspunkt til $endretTidspunkt på fagområdet") {
                    ReberegnEvaluator.erReberegningKvalifisert(
                        eksisterende,
                        trekk.copy(
                            fagomraader =
                                Fagomraader(
                                    listOf(mottattFagomraade.copy(tidsPktRegFagomraade = endretTidspunkt)) +
                                            trekk.fagomraader.fagomraade.drop(1),
                                ),
                        ),
                    ) shouldBe false
                }
            }
        }
    })
