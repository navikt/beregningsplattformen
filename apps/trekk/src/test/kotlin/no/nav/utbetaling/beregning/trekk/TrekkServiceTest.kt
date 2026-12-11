package no.nav.utbetaling.beregning.trekk

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.sql.DataSource

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.postgresql.util.PSQLException

import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.Trekkstatus
import no.nav.utbetaling.beregning.trekk.domain.Trekkvedtak
import no.nav.utbetaling.beregning.trekk.dto.Fagomraade
import no.nav.utbetaling.beregning.trekk.dto.Fagomraader
import no.nav.utbetaling.beregning.trekk.dto.Periode
import no.nav.utbetaling.beregning.trekk.dto.Perioder
import no.nav.utbetaling.beregning.trekk.dto.Trekk
import no.nav.utbetaling.beregning.trekk.listener.PostgresListener
import no.nav.utbetaling.beregning.trekk.repository.TrekkFagomraadeRepository
import no.nav.utbetaling.beregning.trekk.repository.TrekkperiodeRepository
import no.nav.utbetaling.beregning.trekk.repository.TrekkvedtakRepository
import no.nav.utbetaling.beregning.trekk.utils.SqlUtils.transaction
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekk
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekkFagomraade
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekkVedtak
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekkperiode

internal class TrekkServiceTest :
    FunSpec({
        extensions(PostgresListener)

        val dataSource = PostgresListener.dataSource
        val service = TrekkService(dataSource)
        val grunnlag = lagTrekk()
        val periode = grunnlag.perioder.periode.single()
        val fagomraade = grunnlag.fagomraader.fagomraade.single()
        test("endringsplan uten eksisterende vedtak inneholder bare nye gyldige perioder og fagområder") {
            val mottatt =
                grunnlag.copy(
                    perioder =
                        Perioder(
                            listOf(
                                periode,
                                periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null, feilRegPeriode = "J"),
                            ),
                        ),
                    fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(kodeFagomraade = "PEN", feilRegFagomraade = "J"))),
                )
            val plan = TrekkvedtakEndringsplanlegger().planlegg(mottatt)

            plan shouldBe
                TrekkvedtakEndringsplan(
                    nyePerioder = listOf(periode),
                    oppdatertePerioder = emptyList(),
                    fjernedePerioder = emptyList(),
                    nyeFagomraader = listOf(fagomraade),
                    oppdaterteFagomraader = emptyList(),
                    fjernedeFagomraader = emptyList(),
                )
        }

        test("endringsplan skiller nye, oppdaterte, manglende og feilregistrerte perioder og fagområder") {
            val manglendePeriode = periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null)
            val feilregistrertPeriode = periode.copy(periodeFomDato = LocalDate.of(2028, 1, 1), periodeTomDato = null)
            val manglendeFagomraade = fagomraade.copy(kodeFagomraade = "PEN")
            val feilregistrertFagomraade = fagomraade.copy(kodeFagomraade = "UFOR")
            val eksisterende =
                grunnlag.toTrekkVedtak().copy(
                    trekkperioder =
                        listOf(periode, manglendePeriode, feilregistrertPeriode)
                            .map { it.toTrekkperiode(42L, SatsType.M) },
                    fagomraader =
                        listOf(fagomraade, manglendeFagomraade, feilregistrertFagomraade)
                            .map { it.toTrekkFagomraade(42L) },
                )
            val oppdatertPeriode = periode.copy(periodeTomDato = null, sats = BigDecimal("200.00"))
            val nyPeriode = periode.copy(periodeFomDato = LocalDate.of(2029, 1, 1), periodeTomDato = null)
            val oppdatertFagomraade = fagomraade.copy(tidsPktRegFagomraade = regTidspkt.plusHours(1))
            val nyttFagomraade = fagomraade.copy(kodeFagomraade = "DAG")
            val mottatt =
                grunnlag.copy(
                    perioder =
                        Perioder(
                            listOf(
                                oppdatertPeriode,
                                nyPeriode,
                                feilregistrertPeriode.copy(feilRegPeriode = "J", periodeTomDato = LocalDate.of(2028, 12, 31)),
                                periode.copy(periodeFomDato = LocalDate.of(2030, 1, 1), periodeTomDato = null, feilRegPeriode = "J"),
                            ),
                        ),
                    fagomraader =
                        Fagomraader(
                            listOf(
                                oppdatertFagomraade,
                                nyttFagomraade,
                                feilregistrertFagomraade.copy(feilRegFagomraade = "J"),
                                fagomraade.copy(kodeFagomraade = "FEIL", feilRegFagomraade = "J"),
                            ),
                        ),
                )

            val plan = TrekkvedtakEndringsplanlegger().planlegg(mottatt, eksisterende)

            plan shouldBe
                TrekkvedtakEndringsplan(
                    nyePerioder = listOf(nyPeriode),
                    oppdatertePerioder = listOf(oppdatertPeriode),
                    fjernedePerioder = listOf(manglendePeriode, feilregistrertPeriode).map { it.toTrekkperiode(42L, SatsType.M) },
                    nyeFagomraader = listOf(nyttFagomraade),
                    oppdaterteFagomraader = listOf(oppdatertFagomraade),
                    fjernedeFagomraader = listOf(manglendeFagomraade, feilregistrertFagomraade).map { it.toTrekkFagomraade(42L) },
                )
        }

        test("oppretter vedtak med alle felt, perioder og fagområder") {
            val foerLagring = Instant.now().minusSeconds(1)

            val bevisId = service.lagreTrekkvedtakBevis("bevis")
            service.lagEllerOppdaterTrekkvedtak(grunnlag, bevisId)

            val lagret = dataSource.hentVedtak(grunnlag)
            lagret.toTrekk() shouldBe grunnlag.copy(id = lagret.id.shouldNotBeNull().id)
            lagret.mottatt.shouldNotBeNull().isAfter(foerLagring) shouldBe true
            lagret.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(foerLagring) shouldBe true
            lagret.trekkperioder.single().trekkvedtakId shouldBe lagret.id.id
            lagret.fagomraader.single().trekkvedtakId shouldBe lagret.id.id
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
            dataSource.hentBeviskobling(bevisId) shouldBe lagret.id.id
        }

        test("lagrer alle mottatte perioder og fagområder") {
            val trekk =
                grunnlag.copy(
                    perioder =
                        Perioder(
                            listOf(
                                periode.copy(
                                    periodeFomDato = LocalDate.of(2026, 10, 1),
                                    periodeTomDato = LocalDate.of(2026, 10, 31),
                                    sats = BigDecimal("200.00"),
                                ),
                                periode,
                                periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null),
                            ),
                        ),
                    fagomraader =
                        Fagomraader(
                            listOf(fagomraade.copy(kodeFagomraade = "PEN"), fagomraade, fagomraade.copy(kodeFagomraade = "UFOR")),
                        ),
                )

            service.lagEllerOppdaterTrekkvedtak(trekk, service.lagreTrekkvedtakBevis("bevis"))

            val lagret = dataSource.hentVedtak(trekk).toTrekk()
            lagret.perioder.periode.sortedBy { it.periodeFomDato } shouldBe trekk.perioder.periode
            lagret.fagomraader.fagomraade.toSet() shouldBe trekk.fagomraader.fagomraade.toSet()
            dataSource.antallRader() shouldBe listOf(1, 3, 3)
        }

        test("oppretter bare perioder og fagområder som ikke er feilregistrert") {
            val trekk =
                grunnlag.copy(
                    perioder =
                        Perioder(
                            listOf(
                                periode,
                                periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null, feilRegPeriode = "j"),
                            ),
                        ),
                    fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(kodeFagomraade = "PEN", feilRegFagomraade = "j"))),
                )
            val bevisId = service.lagreTrekkvedtakBevis("bevis")

            service.lagEllerOppdaterTrekkvedtak(trekk, bevisId)

            val lagret = dataSource.hentVedtak(trekk)
            lagret.toTrekk() shouldBe grunnlag.copy(id = lagret.id.shouldNotBeNull().id)
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
            dataSource.hentBeviskobling(bevisId) shouldBe lagret.id.id

            service.lagEllerOppdaterTrekkvedtak(trekk, bevisId)

            dataSource.hentVedtak(trekk).copy(mottatt = lagret.mottatt) shouldBe lagret
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
        }

        test("oppretter vedtak uten perioder og fagområder når alle er feilregistrert") {
            val trekk =
                grunnlag.copy(
                    perioder = Perioder(listOf(periode.copy(feilRegPeriode = "J"))),
                    fagomraader = Fagomraader(listOf(fagomraade.copy(feilRegFagomraade = "J"))),
                )
            val bevisId = service.lagreTrekkvedtakBevis("bevis")

            service.lagEllerOppdaterTrekkvedtak(trekk, bevisId)

            val lagret = dataSource.hentVedtak(trekk)
            lagret.trekkperioder shouldBe emptyList()
            lagret.fagomraader shouldBe emptyList()
            dataSource.antallRader() shouldBe listOf(1, 0, 0)
            dataSource.hentBeviskobling(bevisId) shouldBe lagret.id.shouldNotBeNull().id

            service.lagEllerOppdaterTrekkvedtak(trekk, bevisId)

            dataSource.hentVedtak(trekk).copy(mottatt = lagret.mottatt) shouldBe lagret
            dataSource.antallRader() shouldBe listOf(1, 0, 0)
        }

        SatsType.entries.forEach { satstype ->
            test("normaliserer og lagrer satstype $satstype") {
                val trekk =
                    grunnlag.copy(
                        kodeTrekkAlternativ = "LOP${satstype.name.lowercase()}",
                        belopSaldo = BigDecimal("100"),
                        trekkstatus = null,
                        perioder = Perioder(listOf(periode.copy(sats = BigDecimal("100.000"), feilRegPeriode = "n"))),
                        fagomraader = Fagomraader(listOf(fagomraade.copy(feilRegFagomraade = "n"))),
                    )

                service.lagEllerOppdaterTrekkvedtak(trekk, service.lagreTrekkvedtakBevis("bevis"))

                val lagret = dataSource.hentVedtak(trekk)
                lagret.kodeTrekkAlternativ shouldBe "LOP${satstype.name}"
                lagret.belopSaldo shouldBe BigDecimal("100.00")
                lagret.trekkstatus.name shouldBe "LOPE"
                lagret.trekkperioder.single().satstype shouldBe satstype
                lagret.trekkperioder.single().sats shouldBe BigDecimal("100.00")
                lagret
                    .toTrekk()
                    .perioder.periode
                    .single()
                    .feilRegPeriode shouldBe "N"
                lagret
                    .toTrekk()
                    .fagomraader.fagomraade
                    .single()
                    .feilRegFagomraade shouldBe "N"
            }
        }

        test("oppdaterer vedtaksfeltene og beholder intern ID") {
            val opprinnelig = dataSource.lagreGrunnlag(grunnlag)
            val endret =
                grunnlag.copy(
                    kodeTrekktype = "ENDRET",
                    kreditorIdTss = "nyKreditor",
                    kreditorTrekkId = "nyKreditorTrekkId",
                    kreditorRef = "nyReferanse",
                    kreditorKid = "nyKid",
                    debitorId = "nyDebitor",
                    belopSaldo = BigDecimal("250.00"),
                    datoPriFom = LocalDate.of(2026, 10, 1),
                    datoGyldigTom = LocalDate.of(2027, 12, 31),
                    trekkstatus = "HVIL",
                    enhet = "nyEnhet",
                    kilde = "nyKilde",
                    brukerId = "nyBruker",
                    tidsPktReg = regTidspkt.plusHours(1),
                )

            val bevisId = service.lagreTrekkvedtakBevis("bevis")
            service.lagEllerOppdaterTrekkvedtak(endret, bevisId)

            val lagret = dataSource.hentVedtak(endret)
            lagret.toTrekk() shouldBe endret.copy(id = opprinnelig.id.shouldNotBeNull().id)
            lagret.trekkperioder shouldBe opprinnelig.trekkperioder
            lagret.fagomraader shouldBe opprinnelig.fagomraader
            lagret.mottatt.shouldNotBeNull().isAfter(tidspunktIFortid) shouldBe true
            lagret.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(tidspunktIFortid) shouldBe true
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
            dataSource.hentBeviskobling(bevisId) shouldBe lagret.id.shouldNotBeNull().id
        }

        test("legger til, oppdaterer og fjerner perioder og fagområder uten å påvirke andre trekkvedtak") {
            val opprinneligTrekk =
                grunnlag.copy(
                    perioder = Perioder(listOf(periode, periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null))),
                    fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(kodeFagomraade = "PEN"))),
                )
            val opprinneligVedtak = dataSource.lagreGrunnlag(opprinneligTrekk)
            val annetTrekk = opprinneligTrekk.copy(trekkvedtakId = 43L)
            val annetVedtak = dataSource.lagreGrunnlag(annetTrekk)
            val endret =
                opprinneligTrekk.copy(
                    kodeTrekkAlternativ = "LOPP",
                    perioder =
                        Perioder(
                            listOf(
                                periode.copy(sats = BigDecimal("25.00")),
                                periode.copy(periodeFomDato = LocalDate.of(2028, 1, 1), periodeTomDato = null),
                            ),
                        ),
                    fagomraader = Fagomraader(listOf(fagomraade.copy(feilRegFagomraade = "J"), fagomraade.copy(kodeFagomraade = "UFOR"))),
                )

            service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("bevis"))

            val lagret = dataSource.hentVedtak(endret)
            val forventet = endret.copy(fagomraader = Fagomraader(endret.fagomraader.fagomraade.filter { it.feilRegFagomraade != "J" }))
            lagret.toTrekk().sortert() shouldBe forventet.copy(id = opprinneligVedtak.id.shouldNotBeNull().id).sortert()
            lagret.trekkperioder.single { it.datoFom == periode.periodeFomDato }.id shouldBe opprinneligVedtak.trekkperioder.first().id
            dataSource.hentVedtak(annetTrekk) shouldBe annetVedtak
            dataSource.antallRader() shouldBe listOf(2, 4, 3)
        }

        test("endret rekkefølge på perioder og fagområder endrer ikke innhold, interne ID-er eller kvalifiseringstidspunkt") {
            val trekk =
                grunnlag.copy(
                    perioder = Perioder(listOf(periode, periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null))),
                    fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(kodeFagomraade = "PEN"))),
                )
            val opprinneligVedtak = dataSource.lagreGrunnlag(trekk)
            val endret =
                trekk.copy(
                    perioder = Perioder(trekk.perioder.periode.reversed()),
                    fagomraader = Fagomraader(trekk.fagomraader.fagomraade.reversed()),
                )

            service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("bevis"))

            val lagret = dataSource.hentVedtak(endret)
            lagret.toTrekk().sortert() shouldBe opprinneligVedtak.toTrekk().sortert()
            lagret.trekkperioder.toSet() shouldBe opprinneligVedtak.trekkperioder.toSet()
            lagret.fagomraader.toSet() shouldBe opprinneligVedtak.fagomraader.toSet()
            lagret.tidspktReberegnKvalifisert shouldBe opprinneligVedtak.tidspktReberegnKvalifisert
            lagret.mottatt.shouldNotBeNull().isAfter(tidspunktIFortid) shouldBe true
        }

        test("gjenoppretter perioder og fagområder når feilregistrering oppheves") {
            val opprinnelig = dataSource.lagreGrunnlag(grunnlag)
            val feilregistrert =
                grunnlag.copy(
                    perioder = Perioder(listOf(periode.copy(feilRegPeriode = "J"))),
                    fagomraader = Fagomraader(listOf(fagomraade.copy(feilRegFagomraade = "J"))),
                )
            service.lagEllerOppdaterTrekkvedtak(feilregistrert, service.lagreTrekkvedtakBevis("feilregistrert"))
            dataSource.antallRader() shouldBe listOf(1, 0, 0)

            service.lagEllerOppdaterTrekkvedtak(grunnlag, service.lagreTrekkvedtakBevis("gjenopprettet"))

            val lagret = dataSource.hentVedtak(grunnlag)
            lagret.toTrekk() shouldBe grunnlag.copy(id = opprinnelig.id.shouldNotBeNull().id)
            lagret.trekkperioder
                .single()
                .id
                .shouldNotBeNull() shouldNotBe opprinnelig.trekkperioder.single().id
            lagret.fagomraader
                .single()
                .id
                .shouldNotBeNull() shouldNotBe opprinnelig.fagomraader.single().id
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
        }

        Trekkstatus.entries.forEach { status ->
            test("normaliserer og lagrer trekkvedtaksstatus $status ved opprettelse og oppdatering") {
                val trekk = grunnlag.copy(trekkstatus = status.name.lowercase())
                service.lagEllerOppdaterTrekkvedtak(trekk, service.lagreTrekkvedtakBevis("opprettet"))
                dataSource.hentVedtak(trekk).trekkstatus shouldBe status

                val endretStatus = Trekkstatus.entries[(status.ordinal + 1) % Trekkstatus.entries.size]
                service.lagEllerOppdaterTrekkvedtak(
                    trekk.copy(trekkstatus = endretStatus.name.lowercase()),
                    service.lagreTrekkvedtakBevis("oppdatert"),
                )

                dataSource.hentVedtak(trekk).trekkstatus shouldBe endretStatus
                dataSource.antallRader() shouldBe listOf(1, 1, 1)
            }
        }

        test("utelater feilregistrerte fagområder fra nye og oppdaterte rader og fjerner lagrede rader") {
            val beholdtFagomraade = fagomraade.copy(kodeFagomraade = "PEN")
            val nyttFagomraade = fagomraade.copy(kodeFagomraade = "UFOR")
            val opprinneligTrekk = grunnlag.copy(fagomraader = Fagomraader(listOf(fagomraade, beholdtFagomraade)))
            val opprinnelig = dataSource.lagreGrunnlag(opprinneligTrekk)
            val endret =
                grunnlag.copy(
                    fagomraader =
                        Fagomraader(
                            listOf(
                                fagomraade.copy(feilRegFagomraade = "J"),
                                beholdtFagomraade,
                                nyttFagomraade,
                                fagomraade.copy(kodeFagomraade = "FEIL", feilRegFagomraade = "J"),
                            ),
                        ),
                )
            val planlegger = TrekkvedtakEndringsplanlegger()
            val plan = planlegger.planlegg(endret, opprinnelig)

            plan.nyeFagomraader shouldBe listOf(nyttFagomraade)
            plan.oppdaterteFagomraader shouldBe listOf(beholdtFagomraade)
            plan.fjernedeFagomraader shouldBe opprinnelig.fagomraader.filter { it.fagomraadeKode == fagomraade.kodeFagomraade }
            planlegger.planlegg(endret).nyeFagomraader shouldBe listOf(beholdtFagomraade, nyttFagomraade)

            service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("bevis"))

            val lagret = dataSource.hentVedtak(endret)
            lagret
                .toTrekk()
                .fagomraader.fagomraade
                .toSet() shouldBe setOf(beholdtFagomraade, nyttFagomraade)
            lagret.fagomraader.single { it.fagomraadeKode == beholdtFagomraade.kodeFagomraade }.id shouldBe
                opprinnelig.fagomraader.single { it.fagomraadeKode == beholdtFagomraade.kodeFagomraade }.id
            dataSource.antallRader() shouldBe listOf(1, 1, 2)

            val gjentattPlan = planlegger.planlegg(endret, lagret)
            gjentattPlan.nyeFagomraader shouldBe emptyList()
            gjentattPlan.fjernedeFagomraader shouldBe emptyList()
            gjentattPlan.oppdaterteFagomraader shouldBe listOf(beholdtFagomraade, nyttFagomraade)
        }

        listOf(null, LocalDate.of(2026, 12, 31)).forEach { sluttdato ->
            test("fjerner en feilregistrert periode med opprinnelig sluttdato $sluttdato") {
                val opprinneligPeriode = periode.copy(periodeTomDato = sluttdato)
                val beholdtPeriode = periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null)
                val opprinneligTrekk = grunnlag.copy(perioder = Perioder(listOf(opprinneligPeriode, beholdtPeriode)))
                val opprinnelig = dataSource.lagreGrunnlag(opprinneligTrekk)
                val endret =
                    grunnlag.copy(
                        perioder =
                            Perioder(
                                listOf(
                                    opprinneligPeriode.copy(feilRegPeriode = "J", periodeTomDato = LocalDate.of(2026, 12, 15)),
                                    beholdtPeriode,
                                ),
                            ),
                    )

                val plan = TrekkvedtakEndringsplanlegger().planlegg(endret, opprinnelig)

                plan.fjernedePerioder shouldBe opprinnelig.trekkperioder.filter { it.datoFom == periode.periodeFomDato }
                plan.oppdatertePerioder shouldBe listOf(beholdtPeriode)
                plan.nyePerioder shouldBe emptyList()

                service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("bevis"))

                val lagret = dataSource.hentVedtak(endret)
                lagret.trekkperioder shouldBe opprinnelig.trekkperioder.filter { it.datoFom == beholdtPeriode.periodeFomDato }
                lagret.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(tidspunktIFortid) shouldBe true
                dataSource.antallRader() shouldBe listOf(1, 1, 1)

                val gjentattPlan = TrekkvedtakEndringsplanlegger().planlegg(endret, lagret)
                gjentattPlan.fjernedePerioder shouldBe emptyList()
                gjentattPlan.nyePerioder shouldBe emptyList()
            }
        }

        listOf(
            "åpen til lukket" to (null to LocalDate.of(2026, 12, 31)),
            "lukket til åpen" to (LocalDate.of(2026, 12, 31) to null),
            "lukket til ny sluttdato" to (LocalDate.of(2026, 12, 31) to LocalDate.of(2027, 1, 31)),
        ).forEach { (beskrivelse, datoer) ->
            test("lagrer endret sluttdato fra $beskrivelse med samme startdato") {
                val opprinneligTrekk = grunnlag.copy(perioder = Perioder(listOf(periode.copy(periodeTomDato = datoer.first))))
                val opprinnelig = dataSource.lagreGrunnlag(opprinneligTrekk)
                val endret = grunnlag.copy(perioder = Perioder(listOf(periode.copy(periodeTomDato = datoer.second))))

                service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("bevis"))

                val lagret = dataSource.hentVedtak(endret)
                lagret.toTrekk().sortert() shouldBe endret.copy(id = opprinnelig.id.shouldNotBeNull().id).sortert()
                lagret.trekkperioder.single().id shouldBe opprinnelig.trekkperioder.single().id
                lagret.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(tidspunktIFortid) shouldBe true
                dataSource.antallRader() shouldBe listOf(1, 1, 1)
            }
        }

        listOf(
            "saldo" to grunnlag.copy(belopSaldo = BigDecimal("200.00")),
            "fjernet saldo" to grunnlag.copy(belopSaldo = null),
            "gyldig til-dato" to grunnlag.copy(datoGyldigTom = LocalDate.of(2027, 12, 31)),
            "fjernet gyldig til-dato" to grunnlag.copy(datoGyldigTom = null),
            "status" to grunnlag.copy(trekkstatus = "HVIL"),
            "startdato" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(periodeFomDato = periode.periodeFomDato.plusDays(1))))),
            "sats" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(sats = BigDecimal("200.00"))))),
            "satstype" to grunnlag.copy(kodeTrekkAlternativ = "LOPP"),
            "periodeflagg" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(feilRegPeriode = "J")))),
            "ny periode" to grunnlag.copy(perioder = Perioder(listOf(periode, periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null)))),
            "fjernede perioder" to grunnlag.copy(perioder = Perioder()),
            "fagområdeflagg" to grunnlag.copy(fagomraader = Fagomraader(listOf(fagomraade.copy(feilRegFagomraade = "J")))),
            "nytt fagområde" to grunnlag.copy(fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(kodeFagomraade = "PEN")))),
            "fjernede fagområder" to grunnlag.copy(fagomraader = Fagomraader()),
        ).forEach { (felt, endret) ->
            test("oppdaterer kvalifiseringstidspunktet ved endret $felt") {
                val opprinnelig = dataSource.lagreGrunnlag(grunnlag)

                service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("bevis"))

                val lagret = dataSource.hentVedtak(endret)
                lagret.id shouldBe opprinnelig.id
                val forventet =
                    endret.copy(
                        perioder = Perioder(endret.perioder.periode.filter { it.feilRegPeriode != "J" }),
                        fagomraader = Fagomraader(endret.fagomraader.fagomraade.filter { it.feilRegFagomraade != "J" }),
                    )
                lagret.toTrekk().sortert() shouldBe forventet.copy(id = opprinnelig.id.shouldNotBeNull().id).sortert()
                lagret.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(tidspunktIFortid) shouldBe true

                ReberegnEvaluator.erReberegningKvalifisert(lagret, endret) shouldBe false
                service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("gjentatt bevis"))
                dataSource.hentVedtak(endret).tidspktReberegnKvalifisert shouldBe lagret.tidspktReberegnKvalifisert
            }
        }

        listOf(
            "med gyldige rader" to grunnlag,
            "uten gyldige rader" to grunnlag.copy(perioder = Perioder(), fagomraader = Fagomraader()),
        ).forEach { (beskrivelse, opprinneligTrekk) ->
            test("ignorerer nye feilregistrerte rader $beskrivelse ved kvalifisering") {
                val opprinnelig = dataSource.lagreGrunnlag(opprinneligTrekk)
                val mottatt =
                    opprinneligTrekk.copy(
                        perioder =
                            Perioder(
                                opprinneligTrekk.perioder.periode +
                                    periode.copy(
                                        periodeFomDato = LocalDate.of(2027, 1, 1),
                                        periodeTomDato = null,
                                        sats = BigDecimal("999.00"),
                                        feilRegPeriode = "j",
                                    ),
                            ),
                        fagomraader =
                            Fagomraader(
                                opprinneligTrekk.fagomraader.fagomraade +
                                    fagomraade.copy(kodeFagomraade = "FEIL", feilRegFagomraade = "j"),
                            ),
                    )
                val bevisId = service.lagreTrekkvedtakBevis("bevis")

                ReberegnEvaluator.erReberegningKvalifisert(opprinnelig, mottatt) shouldBe false
                repeat(2) {
                    service.lagEllerOppdaterTrekkvedtak(mottatt, bevisId)

                    val lagret = dataSource.hentVedtak(mottatt)
                    lagret.trekkperioder shouldBe opprinnelig.trekkperioder
                    lagret.fagomraader shouldBe opprinnelig.fagomraader
                    lagret.tidspktReberegnKvalifisert shouldBe opprinnelig.tidspktReberegnKvalifisert
                }
            }
        }

        test("beholder kvalifiseringstidspunktet ved metadataendringer og lik belopSaldo") {
            val opprinnelig = dataSource.lagreGrunnlag(grunnlag)
            val endret =
                grunnlag.copy(
                    kodeTrekktype = "ANNEN",
                    kodeTrekkAlternativ = "LOPM",
                    debitorId = "nyDebitor",
                    kreditorRef = "nyReferanse",
                    datoPriFom = LocalDate.of(2026, 10, 1),
                    enhet = "nyEnhet",
                    kilde = "nyKilde",
                    brukerId = "nyBruker",
                    tidsPktReg = regTidspkt.plusHours(1),
                    trekkstatus = null,
                    belopSaldo = BigDecimal("100"),
                    perioder = Perioder(listOf(periode.copy(sats = BigDecimal("100.0"), feilRegPeriode = "n", brukerIdPeriode = "nyBruker"))),
                    fagomraader = Fagomraader(listOf(fagomraade.copy(feilRegFagomraade = "n", tidsPktRegFagomraade = regTidspkt.plusHours(1)))),
                )

            service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("bevis"))

            val lagret = dataSource.hentVedtak(endret)
            lagret.tidspktReberegnKvalifisert shouldBe opprinnelig.tidspktReberegnKvalifisert
            lagret.kodeTrekkAlternativ shouldBe "LOPM"
            lagret.kreditorRef shouldBe "nyReferanse"
            lagret.trekkperioder.single().bruker shouldBe "nyBruker"
            lagret.fagomraader.single().tidspktReg shouldBe regTidspkt.plusHours(1)
        }

        listOf(
            "periodebruker" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(brukerIdPeriode = "nyBruker")))),
            "nyere periodetidspunkt" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(tidsPktRegPeriode = regTidspkt.plusHours(1))))),
            "eldre periodetidspunkt" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(tidsPktRegPeriode = regTidspkt.minusHours(1))))),
            "nyere fagområdetidspunkt" to grunnlag.copy(fagomraader = Fagomraader(listOf(fagomraade.copy(tidsPktRegFagomraade = regTidspkt.plusHours(1))))),
            "eldre fagområdetidspunkt" to grunnlag.copy(fagomraader = Fagomraader(listOf(fagomraade.copy(tidsPktRegFagomraade = regTidspkt.minusHours(1))))),
        ).forEach { (felt, endret) ->
            test("lagrer endret $felt uten å kvalifisere for reberegning") {
                val opprinnelig = dataSource.lagreGrunnlag(grunnlag)
                val bevisId = service.lagreTrekkvedtakBevis("bevis")

                service.lagEllerOppdaterTrekkvedtak(endret, bevisId)

                val lagret = dataSource.hentVedtak(endret)
                lagret.toTrekk() shouldBe endret.copy(id = opprinnelig.id.shouldNotBeNull().id)
                lagret.trekkperioder.single().id shouldBe opprinnelig.trekkperioder.single().id
                lagret.fagomraader.single().id shouldBe opprinnelig.fagomraader.single().id
                lagret.tidspktReberegnKvalifisert shouldBe opprinnelig.tidspktReberegnKvalifisert
                dataSource.hentBeviskobling(bevisId) shouldBe opprinnelig.id.id
            }
        }

        listOf("samme" to regTidspkt, "eldre" to regTidspkt.minusHours(1)).forEach { (beskrivelse, tidspunkt) ->
            test("bruker sist mottatte innhold med $beskrivelse kildetidspunkt") {
                dataSource.lagreGrunnlag(grunnlag)
                val endret = grunnlag.copy(tidsPktReg = tidspunkt, belopSaldo = BigDecimal("200.00"))

                service.lagEllerOppdaterTrekkvedtak(endret, service.lagreTrekkvedtakBevis("bevis"))

                val lagret = dataSource.hentVedtak(endret)
                lagret.tidspktReg shouldBe tidspunkt
                lagret.belopSaldo shouldBe BigDecimal("200.00")
                lagret.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(tidspunktIFortid) shouldBe true
            }
        }

        test("gjentatt behandling oppdaterer mottatt uten å duplisere trekkvedtaket, perioder eller fagområder") {
            val opprinnelig = dataSource.lagreGrunnlag(grunnlag)

            val bevisId = service.lagreTrekkvedtakBevis("bevis", "ID:gjentatt")
            repeat(2) {
                service.lagreTrekkvedtakBevis("bevis", "ID:gjentatt") shouldBe bevisId
                service.lagEllerOppdaterTrekkvedtak(grunnlag, bevisId)
            }

            val lagret = dataSource.hentVedtak(grunnlag)
            lagret.copy(mottatt = opprinnelig.mottatt) shouldBe opprinnelig
            lagret.mottatt.shouldNotBeNull().isAfter(tidspunktIFortid) shouldBe true
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
            dataSource.historikk() shouldBe listOf("bevis")
            dataSource.hentBeviskobling(bevisId) shouldBe lagret.id.shouldNotBeNull().id
        }

        test("lagrer råmeldingen separat og dedupliserer på meldingsID") {
            val bevis = """{"trekk":"testmelding"}"""

            val bevisId = service.lagreTrekkvedtakBevis(bevis, "ID:1")
            service.lagreTrekkvedtakBevis(bevis, "ID:1") shouldBe bevisId
            (service.lagreTrekkvedtakBevis(bevis, "ID:2") != bevisId) shouldBe true

            dataSource.historikk() shouldBe listOf(bevis, bevis)
            dataSource.antallRader() shouldBe listOf(0, 0, 0)
        }

        test("lagrer hvert bevis når meldingsID mangler") {
            val foersteId = service.lagreTrekkvedtakBevis("bevis")
            (service.lagreTrekkvedtakBevis("bevis") != foersteId) shouldBe true

            dataSource.historikk() shouldBe listOf("bevis", "bevis")
        }

        test("beholder originalt bevis når samme meldingsID mottas igjen") {
            val bevisId = service.lagreTrekkvedtakBevis("original", "ID:1")

            service.lagreTrekkvedtakBevis("endret", "ID:1") shouldBe bevisId

            dataSource.historikk() shouldBe listOf("original")
        }

        test("ruller tilbake opprettelse når trekkbeviset mangler") {
            shouldThrow<IllegalStateException> {
                service.lagEllerOppdaterTrekkvedtak(grunnlag, Long.MAX_VALUE)
            }

            dataSource.antallRader() shouldBe listOf(0, 0, 0)
            dataSource.historikk() shouldBe emptyList()
        }

        test("ruller tilbake oppdatering når trekkbeviset mangler") {
            val opprinnelig = dataSource.lagreGrunnlag(grunnlag)
            val endret =
                grunnlag.copy(
                    belopSaldo = BigDecimal("200.00"),
                    perioder =
                        Perioder(
                            listOf(
                                periode.copy(sats = BigDecimal("250.00")),
                                periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null),
                            ),
                        ),
                    fagomraader = Fagomraader(listOf(fagomraade.copy(kodeFagomraade = "PEN"))),
                )

            shouldThrow<IllegalStateException> {
                service.lagEllerOppdaterTrekkvedtak(endret, Long.MAX_VALUE)
            }

            dataSource.hentVedtak(grunnlag) shouldBe opprinnelig
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
            dataSource.historikk() shouldBe emptyList()
        }

        test("ruller tilbake endringer på et eksisterende trekkvedtak når beviset tilhører et annet trekkvedtak") {
            val bevisId = service.lagreTrekkvedtakBevis("bevis")
            service.lagEllerOppdaterTrekkvedtak(grunnlag, bevisId)
            val foerste = dataSource.hentVedtak(grunnlag)
            val annetTrekk = grunnlag.copy(trekkvedtakId = 43L)
            val andre = dataSource.lagreGrunnlag(annetTrekk)

            shouldThrow<IllegalStateException> {
                service.lagEllerOppdaterTrekkvedtak(
                    annetTrekk.copy(belopSaldo = BigDecimal("200.00"), perioder = Perioder(), fagomraader = Fagomraader()),
                    bevisId,
                )
            }

            dataSource.hentVedtak(grunnlag) shouldBe foerste
            dataSource.hentVedtak(annetTrekk) shouldBe andre
            dataSource.hentBeviskobling(bevisId) shouldBe foerste.id.shouldNotBeNull().id
            dataSource.antallRader() shouldBe listOf(2, 2, 2)
        }

        test("beholder koblingen fra tidligere bevis når et nytt bevis oppdaterer samme trekkvedtak") {
            val foersteBevisId = service.lagreTrekkvedtakBevis("første", "ID:1")
            service.lagEllerOppdaterTrekkvedtak(grunnlag, foersteBevisId)
            val id =
                dataSource
                    .hentVedtak(grunnlag)
                    .id
                    .shouldNotBeNull()
                    .id
            val andreBevisId = service.lagreTrekkvedtakBevis("andre", "ID:2")

            service.lagEllerOppdaterTrekkvedtak(grunnlag.copy(belopSaldo = BigDecimal("200.00")), andreBevisId)

            dataSource.hentBeviskobling(foersteBevisId) shouldBe id
            dataSource.hentBeviskobling(andreBevisId) shouldBe id
            dataSource.historikk() shouldBe listOf("første", "andre")
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
        }

        test("flytter ikke et trekkbevis til et annet trekkvedtak") {
            val bevisId = service.lagreTrekkvedtakBevis("bevis")
            service.lagEllerOppdaterTrekkvedtak(grunnlag, bevisId)
            val opprinnelig = dataSource.hentVedtak(grunnlag)

            shouldThrow<IllegalStateException> {
                service.lagEllerOppdaterTrekkvedtak(grunnlag.copy(trekkvedtakId = 43L), bevisId)
            }

            dataSource.hentVedtak(grunnlag) shouldBe opprinnelig
            dataSource.hentBeviskobling(bevisId) shouldBe opprinnelig.id.shouldNotBeNull().id
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
            dataSource.historikk() shouldBe listOf("bevis")
        }

        test("ruller tilbake opprettelse ved lagringsfeil og beholder det separat lagrede beviset") {
            val ugyldig = grunnlag.copy(perioder = Perioder(listOf(periode, periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null, sats = BigDecimal("1000000000.00")))))
            val bevisId = service.lagreTrekkvedtakBevis("bevis", "ID:rollback")

            shouldThrow<PSQLException> { service.lagEllerOppdaterTrekkvedtak(ugyldig, bevisId) }.sqlState shouldBe "22003"

            dataSource.antallRader() shouldBe listOf(0, 0, 0)
            dataSource.historikk() shouldBe listOf("bevis")
            dataSource.hentBeviskobling(bevisId) shouldBe null
            service.lagreTrekkvedtakBevis("bevis", "ID:rollback") shouldBe bevisId
            service.lagEllerOppdaterTrekkvedtak(grunnlag, bevisId)
            dataSource.hentBeviskobling(bevisId) shouldBe
                dataSource
                    .hentVedtak(grunnlag)
                    .id
                    .shouldNotBeNull()
                    .id
        }

        test("ruller tilbake trekkvedtaksendringer, periodesletting og historikk ved lagringsfeil") {
            val opprinnelig = dataSource.lagreGrunnlag(grunnlag)
            val bevisId = service.lagreTrekkvedtakBevis("bevis", "ID:rollback")
            val endret =
                grunnlag.copy(
                    kreditorRef = "endret",
                    perioder =
                        Perioder(
                            listOf(
                                periode.copy(periodeFomDato = LocalDate.of(2026, 10, 1)),
                                periode.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null, sats = BigDecimal("1000000000.00")),
                            ),
                        ),
                )

            shouldThrow<PSQLException> { service.lagEllerOppdaterTrekkvedtak(endret, bevisId) }.sqlState shouldBe "22003"

            dataSource.hentVedtak(grunnlag) shouldBe opprinnelig
            dataSource.antallRader() shouldBe listOf(1, 1, 1)
            dataSource.historikk() shouldBe listOf("bevis")
            dataSource.hentBeviskobling(bevisId) shouldBe null
        }

        listOf(
            "manglende ID" to grunnlag.copy(trekkvedtakId = null),
            "tom trekktype" to grunnlag.copy(kodeTrekktype = " "),
            "tom debitor-ID" to grunnlag.copy(debitorId = " "),
            "tom bruker" to grunnlag.copy(brukerId = " "),
            "kort trekkalternativ" to grunnlag.copy(kodeTrekkAlternativ = "M"),
            "tomt prefiks i trekkalternativet" to grunnlag.copy(kodeTrekkAlternativ = "   M"),
            "dupliserte periodestarter" to grunnlag.copy(perioder = Perioder(listOf(periode, periode.copy(periodeTomDato = null)))),
            "dupliserte fagområdekoder" to grunnlag.copy(fagomraader = Fagomraader(listOf(fagomraade, fagomraade.copy(feilRegFagomraade = "J")))),
            "ukjent satstype" to grunnlag.copy(kodeTrekkAlternativ = "LOPX"),
            "ukjent status" to grunnlag.copy(trekkstatus = "UKJENT"),
            "saldo med for mange desimaler" to grunnlag.copy(belopSaldo = BigDecimal("100.001")),
            "manglende sats" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(sats = null)))),
            "sats med for mange desimaler" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(sats = BigDecimal("100.001"))))),
            "sluttdato før startdato" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(periodeTomDato = periode.periodeFomDato.minusDays(1))))),
            "tom periodebruker" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(brukerIdPeriode = " ")))),
            "ukjent periodeflagg" to grunnlag.copy(perioder = Perioder(listOf(periode.copy(feilRegPeriode = "?")))),
            "tom fagområdekode" to grunnlag.copy(fagomraader = Fagomraader(listOf(fagomraade.copy(kodeFagomraade = " ")))),
            "ukjent fagområdeflagg" to grunnlag.copy(fagomraader = Fagomraader(listOf(fagomraade.copy(feilRegFagomraade = "?")))),
        ).forEach { (beskrivelse, ugyldig) ->
            test("avviser $beskrivelse før opprettelse og oppdatering") {
                val bevisId = service.lagreTrekkvedtakBevis("bevis")
                shouldThrow<IllegalArgumentException> { service.lagEllerOppdaterTrekkvedtak(ugyldig, bevisId) }
                dataSource.antallRader() shouldBe listOf(0, 0, 0)
                val opprinnelig = dataSource.lagreGrunnlag(grunnlag)

                shouldThrow<IllegalArgumentException> { service.lagEllerOppdaterTrekkvedtak(ugyldig, bevisId) }

                dataSource.hentVedtak(grunnlag) shouldBe opprinnelig
                dataSource.historikk() shouldBe listOf("bevis")
                dataSource.hentBeviskobling(bevisId) shouldBe null
            }
        }

        listOf(
            "vintertid" to (LocalDateTime.of(2026, 1, 15, 12, 0) to Instant.parse("2026-01-15T11:00:00Z")),
            "sommertid" to (LocalDateTime.of(2026, 7, 15, 12, 0) to Instant.parse("2026-07-15T10:00:00Z")),
        ).forEach { (sesong, tidspunkt) ->
            test("lagrer kildetidspunkter som Europe/Oslo ved $sesong uavhengig av databasens tidssone") {
                val (lokaltTidspunkt, forventetInstant) = tidspunkt
                val trekk =
                    grunnlag.copy(
                        tidsPktReg = lokaltTidspunkt,
                        perioder = Perioder(listOf(periode.copy(tidsPktRegPeriode = lokaltTidspunkt))),
                        fagomraader = Fagomraader(listOf(fagomraade.copy(tidsPktRegFagomraade = lokaltTidspunkt))),
                    )
                HikariDataSource(
                    HikariConfig().apply {
                        jdbcUrl = PostgresListener.container.jdbcUrl
                        username = PostgresListener.container.username
                        password = PostgresListener.container.password
                        connectionInitSql = "SET TIME ZONE 'America/New_York'"
                        minimumIdle = 0
                        maximumPoolSize = 1
                    },
                ).use { annenTidssone ->
                    val annenService = TrekkService(annenTidssone)
                    annenService.lagEllerOppdaterTrekkvedtak(trekk, annenService.lagreTrekkvedtakBevis("bevis"))

                    annenTidssone.transaction(readOnly = false) { tx ->
                        listOf("trekkvedtak", "trekkperiode", "trekk_i_fagomraade").forEach { tabell ->
                            tx
                                .createQuery("SELECT tidspkt_reg FROM $tabell")
                                .map { resultSet, _ -> resultSet.getObject("tidspkt_reg", OffsetDateTime::class.java).toInstant() }
                                .one() shouldBe forventetInstant
                        }
                    }
                }
                val lagret = dataSource.hentVedtak(trekk)
                lagret.tidspktReg shouldBe lokaltTidspunkt
                lagret.trekkperioder.single().tidspktReg shouldBe lokaltTidspunkt
                lagret.fagomraader.single().tidspktReg shouldBe lokaltTidspunkt
            }
        }
    })

private val regTidspkt = LocalDateTime.of(2026, 11, 23, 12, 0)
private val tidspunktIFortid = Instant.parse("2000-01-01T00:00:00Z")

private fun Trekk.sortert(): Trekk =
    copy(
        perioder = Perioder(perioder.periode.sortedBy { it.periodeFomDato }),
        fagomraader = Fagomraader(fagomraader.fagomraade.sortedBy { it.kodeFagomraade }),
    )

private fun lagTrekk(): Trekk =
    Trekk(
        trekkvedtakId = 42L,
        kodeTrekktype = "TEST",
        kreditorIdTss = "testKreditor",
        kreditorTrekkId = "testKreditorTrekkId",
        kreditorRef = "testKreditorRef",
        kreditorKid = "testKreditorKid",
        debitorId = "testDebitor",
        kodeTrekkAlternativ = "LOPM",
        belopSaldo = BigDecimal("100.00"),
        datoPriFom = LocalDate.of(2026, 11, 1),
        datoGyldigTom = LocalDate.of(2026, 12, 31),
        trekkstatus = "LOPE",
        enhet = "testEnhet",
        kilde = "testKilde",
        brukerId = "testBruker",
        tidsPktReg = regTidspkt,
        perioder =
            Perioder(
                listOf(
                    Periode(
                        periodeFomDato = LocalDate.of(2026, 11, 1),
                        periodeTomDato = LocalDate.of(2026, 12, 31),
                        sats = BigDecimal("100.00"),
                        feilRegPeriode = "N",
                        brukerIdPeriode = "brukerPeriode",
                        tidsPktRegPeriode = regTidspkt,
                    ),
                ),
            ),
        fagomraader =
            Fagomraader(
                listOf(Fagomraade(kodeFagomraade = "AAP", feilRegFagomraade = "N", tidsPktRegFagomraade = regTidspkt)),
            ),
    )

private fun DataSource.hentVedtak(trekk: Trekk): Trekkvedtak = transaction(readOnly = false) { TrekkvedtakRepository().findByEksternTrekkId(requireNotNull(trekk.trekkvedtakId), it) }.shouldNotBeNull()

private fun DataSource.lagreGrunnlag(trekk: Trekk): Trekkvedtak {
    transaction(readOnly = false) { tx ->
        val id = checkNotNull(TrekkvedtakRepository().insertTrekkvedtak(trekk.toTrekkVedtak(), tx))
        val satstype = SatsType.valueOf(trekk.kodeTrekkAlternativ.takeLast(1))
        trekk.perioder.periode.forEach { TrekkperiodeRepository().insertTrekkperiode(it.toTrekkperiode(id, satstype), tx) }
        trekk.fagomraader.fagomraade.forEach { TrekkFagomraadeRepository().insertTrekkFagomraade(it.toTrekkFagomraade(id), tx) }
        tx
            .createUpdate(
                "UPDATE trekkvedtak SET mottatt = :tidspunkt, tidspkt_reberegn_kvalifisert = :tidspunkt WHERE id = :id",
            ).bindMap(mapOf("tidspunkt" to tidspunktIFortid.atOffset(ZoneOffset.UTC), "id" to id))
            .execute() shouldBe 1
    }
    return hentVedtak(trekk)
}

private fun DataSource.historikk(): List<String> =
    transaction(readOnly = false) { tx ->
        tx
            .createQuery("SELECT trekkvedtak FROM trekkvedtak_historikk ORDER BY id")
            .map { resultSet, _ -> resultSet.getString("trekkvedtak") }
            .list()
    }

private fun DataSource.hentBeviskobling(bevisId: Long): Long? =
    transaction(readOnly = false) { tx ->
        tx
            .createQuery("SELECT trekkvedtak_id FROM trekkvedtak_historikk WHERE id = :id")
            .bind("id", bevisId)
            .map { resultSet, _ -> resultSet.getObject("trekkvedtak_id", Long::class.javaObjectType) }
            .findOne()
            .orElse(null)
    }

private fun DataSource.antallRader(): List<Int> =
    transaction(readOnly = false) { tx ->
        listOf("trekkvedtak", "trekkperiode", "trekk_i_fagomraade").map { tabell ->
            tx
                .createQuery("SELECT COUNT(*) AS antall FROM $tabell")
                .map { resultSet, _ -> resultSet.getInt("antall") }
                .one()
                .shouldNotBeNull()
        }
    }
