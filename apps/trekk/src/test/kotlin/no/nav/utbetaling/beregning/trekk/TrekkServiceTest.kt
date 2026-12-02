package no.nav.utbetaling.beregning.trekk

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import javax.sql.DataSource

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotliquery.queryOf
import org.postgresql.util.PSQLException

import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.TrekkFagomraade
import no.nav.utbetaling.beregning.trekk.domain.Trekkperiode
import no.nav.utbetaling.beregning.trekk.domain.Trekkstatus
import no.nav.utbetaling.beregning.trekk.domain.TrekkvedtakId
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
import no.nav.utbetaling.beregning.trekk.utils.TrekkConverter.toTrekkVedtak

internal class TrekkServiceTest :
    FunSpec({
        extensions(PostgresListener)

        val dataSource = PostgresListener.dataSource
        val repository = TrekkvedtakRepository()
        val service = TrekkService(dataSource = dataSource)

        fun hentVedtak(trekk: Trekk) =
            dataSource
                .transaction { repository.findByEksternTrekkId(trekk.trekkvedtakId!!, it) }
                .shouldNotBeNull()

        fun hentReberegningstidspunkt(trekk: Trekk): Instant? =
            dataSource.transaction { transaksjon ->
                transaksjon.single(
                    queryOf(
                        "SELECT tidspkt_reberegn_kvalifisert FROM trekkvedtak WHERE ekstern_trekk_id = :eksternId",
                        mapOf("eksternId" to trekk.trekkvedtakId),
                    ),
                ) { rad -> rad.instantOrNull("tidspkt_reberegn_kvalifisert") }
            }

        fun settReberegningstidspunktTilFortid(trekk: Trekk): Instant {
            val tidspunkt = Instant.parse("2000-01-01T00:00:00Z")
            dataSource.transaction { transaksjon ->
                transaksjon.update(
                    queryOf(
                        "UPDATE trekkvedtak SET tidspkt_reberegn_kvalifisert = :tidspunkt WHERE ekstern_trekk_id = :eksternId",
                        mapOf("tidspunkt" to tidspunkt.atOffset(ZoneOffset.UTC), "eksternId" to trekk.trekkvedtakId),
                    ),
                )
            } shouldBe 1
            return tidspunkt
        }

        test("persisterer et trekkvedtak med verdier i alle felt") {
            val trekk = lagTrekk()
            val tidspktFoerMottak = Instant.now().minusSeconds(1)

            service.lagEllerOppdaterTrekkvedtak(trekk)

            val persistert =
                dataSource
                    .transaction {
                        repository.findByEksternTrekkId(trekk.trekkvedtakId!!, it)
                    }.shouldNotBeNull()

            (persistert.id.shouldNotBeNull().id > 0) shouldBe true
            persistert.eksternTrekkId shouldBe trekk.trekkvedtakId
            persistert.trekktypeKode shouldBe trekk.kodeTrekktype
            persistert.kodeTrekkAlternativ shouldBe trekk.kodeTrekkAlternativ
            persistert.kreditorIdTss shouldBe trekk.kreditorIdTss
            persistert.kreditorTrekkId shouldBe trekk.kreditorTrekkId
            persistert.kreditorRef shouldBe trekk.kreditorRef
            persistert.kreditorKid shouldBe trekk.kreditorKid
            persistert.debitorId shouldBe trekk.debitorId
            persistert.belopSaldo shouldBe trekk.belopSaldo
            persistert.datoPriFom shouldBe trekk.datoPriFom
            persistert.gyldigTom shouldBe trekk.datoGyldigTom
            persistert.ansvarligEnhet shouldBe trekk.enhet
            persistert.kilde shouldBe trekk.kilde
            persistert.trekkstatus shouldBe Trekkstatus.LOPE
            persistert.bruker shouldBe trekk.brukerId
            persistert.tidspktReg shouldBe regTidspkt
            persistert.mottatt.shouldNotBeNull().isAfter(tidspktFoerMottak) shouldBe true
            persistert.mottatt.shouldNotBeNull().isBefore(Instant.now().plusSeconds(1)) shouldBe true
            persistert.tidspktReberegnKvalifisert.shouldNotBeNull() shouldBe hentReberegningstidspunkt(trekk)

            val periode = persistert.trekkperioder.single()
            (periode.id.shouldNotBeNull().id > 0) shouldBe true
            periode shouldBe
                Trekkperiode(
                    id = periode.id,
                    trekkvedtakId = persistert.id.id,
                    datoFom = LocalDate.of(2026, 11, 1),
                    datoTom = LocalDate.of(2026, 12, 31),
                    sats = BigDecimal("100.00"),
                    satstype = SatsType.M,
                    feilReg = false,
                    bruker = "brukerPeriode",
                    tidspktReg = regTidspkt,
                )
            val fagomraade = persistert.fagomraader.single()
            (fagomraade.id.shouldNotBeNull().id > 0) shouldBe true
            fagomraade shouldBe
                TrekkFagomraade(
                    id = fagomraade.id,
                    trekkvedtakId = persistert.id.id,
                    fagomraadeKode = "AAP",
                    aktiv = true,
                    tidspktReg = regTidspkt,
                )
            dataSource.history() shouldBe emptyList()
            dataSource.rowCounts() shouldBe listOf(1, 1, 1, 0)
        }

        test("persisterer bare perioder og fagomraader med lopenummer 9999") {
            val opprinneligTrekk = lagTrekk()
            val gjeldendePeriode = opprinneligTrekk.perioder.periode.single()
            val gjeldendeFagomraade = opprinneligTrekk.fagomraader.fagomraade.single()

            val trekk =
                opprinneligTrekk.copy(
                    perioder =
                        Perioder(
                            mutableListOf(
                                gjeldendePeriode.copy(lopenrPeriode = 1, sats = BigDecimal("200.00")),
                                gjeldendePeriode,
                                gjeldendePeriode.copy(
                                    periodeFomDato = LocalDate.of(2027, 1, 1),
                                    periodeTomDato = null,
                                ),
                            ),
                        ),
                    fagomraader =
                        Fagomraader(
                            mutableListOf(
                                gjeldendeFagomraade.copy(lopenrFagomraade = 1, kodeFagomraade = "PEN"),
                                gjeldendeFagomraade,
                                gjeldendeFagomraade.copy(kodeFagomraade = "UFOR"),
                            ),
                        ),
                )

            service.lagEllerOppdaterTrekkvedtak(trekk)

            val persistert =
                dataSource
                    .transaction {
                        repository.findByEksternTrekkId(trekk.trekkvedtakId!!, it)
                    }.shouldNotBeNull()

            persistert.trekkperioder.sortedBy { it.datoFom }.map { Triple(it.datoFom, it.datoTom, it.sats) } shouldBe
                listOf(
                    Triple(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 31), BigDecimal("100.00")),
                    Triple(LocalDate.of(2027, 1, 1), null, BigDecimal("100.00")),
                )
            persistert.fagomraader.map { it.fagomraadeKode }.toSet() shouldBe setOf("AAP", "UFOR")
            persistert.trekkperioder.all { it.trekkvedtakId == persistert.id.shouldNotBeNull().id } shouldBe true
            persistert.fagomraader.all { it.trekkvedtakId == persistert.id.shouldNotBeNull().id } shouldBe true
            dataSource.rowCounts() shouldBe listOf(1, 2, 2, 0)
        }

        test("oppdaterer trekkvedtaksfeltene og beholder eksisterende intern ID") {
            val opprinneligTrekk = lagTrekk()
            service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
            val opprinneligVedtak = hentVedtak(opprinneligTrekk)
            val endretTrekk =
                opprinneligTrekk.copy(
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
            val tidspunktFoerOppdatering = Instant.now().minusSeconds(1)

            val opprinneligReberegningstidspunkt = hentReberegningstidspunkt(opprinneligTrekk).shouldNotBeNull()
            service.lagEllerOppdaterTrekkvedtak(endretTrekk)
            val oppdatertVedtak = hentVedtak(endretTrekk)

            oppdatertVedtak.id shouldBe opprinneligVedtak.id
            oppdatertVedtak.eksternTrekkId shouldBe opprinneligTrekk.trekkvedtakId
            oppdatertVedtak.trekktypeKode shouldBe endretTrekk.kodeTrekktype
            oppdatertVedtak.kreditorIdTss shouldBe endretTrekk.kreditorIdTss
            oppdatertVedtak.kreditorTrekkId shouldBe endretTrekk.kreditorTrekkId
            oppdatertVedtak.kreditorRef shouldBe endretTrekk.kreditorRef
            oppdatertVedtak.kreditorKid shouldBe endretTrekk.kreditorKid
            oppdatertVedtak.debitorId shouldBe endretTrekk.debitorId
            oppdatertVedtak.belopSaldo shouldBe endretTrekk.belopSaldo
            oppdatertVedtak.datoPriFom shouldBe endretTrekk.datoPriFom
            oppdatertVedtak.gyldigTom shouldBe endretTrekk.datoGyldigTom
            oppdatertVedtak.trekkstatus shouldBe Trekkstatus.HVIL
            oppdatertVedtak.ansvarligEnhet shouldBe endretTrekk.enhet
            oppdatertVedtak.kilde shouldBe endretTrekk.kilde
            oppdatertVedtak.bruker shouldBe endretTrekk.brukerId
            oppdatertVedtak.tidspktReg shouldBe endretTrekk.tidsPktReg
            oppdatertVedtak.mottatt.shouldNotBeNull().isAfter(tidspunktFoerOppdatering) shouldBe true
            val reberegningstidspunkt = hentReberegningstidspunkt(endretTrekk).shouldNotBeNull()
            reberegningstidspunkt.isAfter(opprinneligReberegningstidspunkt) shouldBe true
            reberegningstidspunkt.isAfter(tidspunktFoerOppdatering) shouldBe true
            reberegningstidspunkt.isBefore(Instant.now().plusSeconds(1)) shouldBe true
            oppdatertVedtak.trekkperioder shouldBe opprinneligVedtak.trekkperioder
            oppdatertVedtak.fagomraader shouldBe opprinneligVedtak.fagomraader
            dataSource.rowCounts() shouldBe listOf(1, 1, 1, 0)
        }

        test("legger til, oppdaterer og fjerner perioder og fagområder uten å endre andre trekkvedtak") {
            val grunnlag = lagTrekk()
            val gjeldendePeriode = grunnlag.perioder.periode.single()
            val gjeldendeFagomraade = grunnlag.fagomraader.fagomraade.single()
            val opprinneligTrekk =
                grunnlag.copy(
                    perioder =
                        Perioder(
                            mutableListOf(
                                gjeldendePeriode,
                                gjeldendePeriode.copy(
                                    periodeFomDato = LocalDate.of(2027, 1, 1),
                                    periodeTomDato = LocalDate.of(2027, 12, 31),
                                ),
                            ),
                        ),
                    fagomraader =
                        Fagomraader(
                            mutableListOf(
                                gjeldendeFagomraade,
                                gjeldendeFagomraade.copy(kodeFagomraade = "PEN"),
                            ),
                        ),
                )
            val annetTrekk = opprinneligTrekk.copy(trekkvedtakId = 43L)
            service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
            service.lagEllerOppdaterTrekkvedtak(annetTrekk)
            val opprinneligTrekkvedtak = hentVedtak(opprinneligTrekk)
            val annetTrekkvedtak = hentVedtak(annetTrekk)
            val annetReberegningstidspunkt = hentReberegningstidspunkt(annetTrekk)
            val endretTrekk =
                opprinneligTrekk.copy(
                    kodeTrekkAlternativ = "LOPP",
                    perioder =
                        Perioder(
                            mutableListOf(
                                gjeldendePeriode.copy(
                                    sats = BigDecimal("25.00"),
                                    feilRegPeriode = "J",
                                    brukerIdPeriode = "nyPeriodebruker",
                                    tidsPktRegPeriode = regTidspkt.plusHours(1),
                                ),
                                gjeldendePeriode.copy(
                                    periodeFomDato = LocalDate.of(2028, 1, 1),
                                    periodeTomDato = null,
                                    sats = BigDecimal("50.00"),
                                ),
                                gjeldendePeriode.copy(periodeFomDato = LocalDate.of(2030, 1, 1), lopenrPeriode = 1),
                            ),
                        ),
                    fagomraader =
                        Fagomraader(
                            mutableListOf(
                                gjeldendeFagomraade.copy(
                                    feilRegFagomraade = "J",
                                    tidsPktRegFagomraade = regTidspkt.plusHours(1),
                                ),
                                gjeldendeFagomraade.copy(kodeFagomraade = "UFOR"),
                                gjeldendeFagomraade.copy(kodeFagomraade = "HIST", lopenrFagomraade = 1),
                            ),
                        ),
                )

            service.lagEllerOppdaterTrekkvedtak(endretTrekk)

            val oppdatertVedtak = hentVedtak(endretTrekk)
            val oppdatertPeriode = oppdatertVedtak.trekkperioder.single { it.datoFom == gjeldendePeriode.periodeFomDato }
            oppdatertPeriode shouldBe
                opprinneligTrekkvedtak.trekkperioder
                    .single { it.datoFom == gjeldendePeriode.periodeFomDato }
                    .copy(
                        sats = BigDecimal("25.00"),
                        satstype = SatsType.P,
                        feilReg = true,
                        bruker = "nyPeriodebruker",
                        tidspktReg = regTidspkt.plusHours(1),
                    )
            val nyPeriode = oppdatertVedtak.trekkperioder.single { it.datoFom == LocalDate.of(2028, 1, 1) }
            nyPeriode.datoTom shouldBe null
            nyPeriode.sats shouldBe BigDecimal("50.00")
            nyPeriode.satstype shouldBe SatsType.P
            nyPeriode.feilReg shouldBe false
            nyPeriode.trekkvedtakId shouldBe opprinneligTrekkvedtak.id.shouldNotBeNull().id
            oppdatertVedtak.trekkperioder.size shouldBe 2
            oppdatertVedtak.fagomraader.map { it.fagomraadeKode }.toSet() shouldBe setOf("AAP", "UFOR")
            oppdatertVedtak.fagomraader.single { it.fagomraadeKode == "AAP" } shouldBe
                opprinneligTrekkvedtak.fagomraader
                    .single { it.fagomraadeKode == "AAP" }
                    .copy(aktiv = false, tidspktReg = regTidspkt.plusHours(1))
            val nyttFagomraade = oppdatertVedtak.fagomraader.single { it.fagomraadeKode == "UFOR" }
            nyttFagomraade.aktiv shouldBe true
            nyttFagomraade.trekkvedtakId shouldBe opprinneligTrekkvedtak.id.shouldNotBeNull().id
            val annetVedtakEtterOppdatering = hentVedtak(annetTrekk)
            annetVedtakEtterOppdatering.trekkperioder shouldBe annetTrekkvedtak.trekkperioder
            annetVedtakEtterOppdatering.fagomraader shouldBe annetTrekkvedtak.fagomraader
            annetVedtakEtterOppdatering.mottatt shouldBe annetTrekkvedtak.mottatt
            hentReberegningstidspunkt(annetTrekk) shouldBe annetReberegningstidspunkt
            dataSource.rowCounts() shouldBe listOf(2, 4, 4, 0)
        }

        listOf("åpen" to null, "lukket" to LocalDate.of(2026, 12, 31)).forEach { (periodetype, sluttdato) ->
            test("oppdaterer en $periodetype periode uten å opprette en ny rad") {
                val grunnlag = lagTrekk()
                val periode =
                    grunnlag.perioder.periode
                        .single()
                        .copy(periodeTomDato = sluttdato)
                val opprinneligTrekk = grunnlag.copy(perioder = Perioder(mutableListOf(periode)))
                service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
                val opprinneligPeriode = hentVedtak(opprinneligTrekk).trekkperioder.single()
                val endretTrekk =
                    opprinneligTrekk.copy(
                        kodeTrekkAlternativ = "LOPD",
                        perioder =
                            Perioder(
                                mutableListOf(
                                    periode.copy(
                                        sats = BigDecimal("200.00"),
                                        feilRegPeriode = "J",
                                        brukerIdPeriode = "endretBruker",
                                        tidsPktRegPeriode = regTidspkt.plusHours(1),
                                    ),
                                ),
                            ),
                    )

                service.lagEllerOppdaterTrekkvedtak(endretTrekk)

                hentVedtak(endretTrekk).trekkperioder.single() shouldBe
                    opprinneligPeriode.copy(
                        sats = BigDecimal("200.00"),
                        satstype = SatsType.D,
                        feilReg = true,
                        bruker = "endretBruker",
                        tidspktReg = regTidspkt.plusHours(1),
                    )
                dataSource.rowCounts() shouldBe listOf(1, 1, 1, 0)
            }
        }

        test("ruller tilbake vedtaksendringer, sletting og innsetting når en senere periode ikke kan lagres") {
            val opprinneligTrekk = lagTrekk()
            service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
            val opprinneligTrekkvedtak = hentVedtak(opprinneligTrekk)
            val endretTrekkvedtakBevis = """{"endring":"ugyldig sats"}"""
            val opprinneligReberegningstidspunkt = hentReberegningstidspunkt(opprinneligTrekk)
            service.lagreTrekkvedtakBevis(endretTrekkvedtakBevis)
            val periode = opprinneligTrekk.perioder.periode.single()
            val endretTrekk =
                opprinneligTrekk.copy(
                    kreditorRef = "endretReferanse",
                    perioder =
                        Perioder(
                            mutableListOf(
                                periode.copy(
                                    periodeFomDato = LocalDate.of(2026, 1, 1),
                                    periodeTomDato = LocalDate.of(2026, 12, 31),
                                ),
                                periode.copy(
                                    periodeFomDato = LocalDate.of(2027, 1, 1),
                                    periodeTomDato = null,
                                    sats = BigDecimal("1000000000.00"), // > max NUMERIC(11,2)
                                ),
                            ),
                        ),
                )

            val feil = shouldThrow<PSQLException> { service.lagEllerOppdaterTrekkvedtak(endretTrekk) }

            feil.sqlState shouldBe "22003" // numeric_value_out_of_range
            val vedtakEtterFeil = hentVedtak(opprinneligTrekk)
            vedtakEtterFeil.kreditorRef shouldBe opprinneligTrekkvedtak.kreditorRef
            vedtakEtterFeil.mottatt shouldBe opprinneligTrekkvedtak.mottatt
            vedtakEtterFeil.trekkperioder shouldBe opprinneligTrekkvedtak.trekkperioder
            vedtakEtterFeil.fagomraader shouldBe opprinneligTrekkvedtak.fagomraader
            hentReberegningstidspunkt(opprinneligTrekk) shouldBe opprinneligReberegningstidspunkt
            dataSource.history() shouldBe listOf(endretTrekkvedtakBevis)
            dataSource.rowCounts() shouldBe listOf(1, 1, 1, 1)
        }

        SatsType.entries.forEach { satsType ->
            test("persisterer satstype $satsType fra kodeTrekkAlternativ") {
                val trekk = lagTrekk().copy(kodeTrekkAlternativ = "LOP${satsType.name}")

                service.lagEllerOppdaterTrekkvedtak(trekk)

                val persistert =
                    dataSource
                        .transaction {
                            repository.findByEksternTrekkId(trekk.trekkvedtakId!!, it)
                        }.shouldNotBeNull()
                persistert.trekkperioder.single().satstype shouldBe satsType
            }
        }

        test("beholder reberegningstidspunktet ved metadataendringer og like beløp med ulik skala") {
            val opprinneligTrekk = lagTrekk()
            service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
            val opprinneligVedtak = hentVedtak(opprinneligTrekk)
            val endretTrekk =
                opprinneligTrekk.copy(
                    datoPriFom = LocalDate.of(2026, 10, 1),
                    debitorId = "nyDebitor",
                    kodeTrekktype = "ANNEN",
                    kodeTrekkAlternativ = "SALM",
                    kreditorIdTss = "nyKreditor",
                    kreditorTrekkId = "nyKreditorTrekkId",
                    kreditorRef = "nyReferanse",
                    kreditorKid = "nyKid",
                    enhet = "nyEnhet",
                    kilde = "nyKilde",
                    brukerId = "nyBruker",
                    trekkstatus = null,
                    belopSaldo = BigDecimal("100"),
                    tidsPktReg = regTidspkt.plusHours(1),
                    perioder =
                        Perioder(
                            opprinneligTrekk.perioder.periode.map {
                                it.copy(
                                    sats = BigDecimal("100.0"),
                                    feilRegPeriode = "n",
                                    brukerIdPeriode = "nyPeriodebruker",
                                    tidsPktRegPeriode = regTidspkt.plusHours(1),
                                )
                            },
                        ),
                    fagomraader =
                        Fagomraader(
                            opprinneligTrekk.fagomraader.fagomraade.map {
                                it.copy(feilRegFagomraade = "n", tidsPktRegFagomraade = regTidspkt.plusHours(1))
                            },
                        ),
                )

            service.lagEllerOppdaterTrekkvedtak(endretTrekk)

            val oppdatertVedtak = hentVedtak(endretTrekk)
            oppdatertVedtak.tidspktReberegnKvalifisert shouldBe opprinneligVedtak.tidspktReberegnKvalifisert
            oppdatertVedtak.datoPriFom shouldBe endretTrekk.datoPriFom
            oppdatertVedtak.debitorId shouldBe endretTrekk.debitorId
            oppdatertVedtak.trekktypeKode shouldBe endretTrekk.kodeTrekktype
            oppdatertVedtak.kodeTrekkAlternativ shouldBe endretTrekk.kodeTrekkAlternativ
            oppdatertVedtak.kreditorIdTss shouldBe endretTrekk.kreditorIdTss
            oppdatertVedtak.kreditorTrekkId shouldBe endretTrekk.kreditorTrekkId
            oppdatertVedtak.kreditorRef shouldBe endretTrekk.kreditorRef
            oppdatertVedtak.kreditorKid shouldBe endretTrekk.kreditorKid
            oppdatertVedtak.ansvarligEnhet shouldBe endretTrekk.enhet
            oppdatertVedtak.kilde shouldBe endretTrekk.kilde
            oppdatertVedtak.bruker shouldBe "nyBruker"
            oppdatertVedtak.tidspktReg shouldBe endretTrekk.tidsPktReg
            oppdatertVedtak.belopSaldo shouldBe BigDecimal("100.00")
            oppdatertVedtak.trekkstatus shouldBe Trekkstatus.LOPE
            oppdatertVedtak.trekkperioder.single() shouldBe
                opprinneligVedtak.trekkperioder.single().copy(bruker = "nyPeriodebruker", tidspktReg = regTidspkt.plusHours(1))
            oppdatertVedtak.fagomraader.single() shouldBe
                opprinneligVedtak.fagomraader.single().copy(tidspktReg = regTidspkt.plusHours(1))
        }

        val grunnlagForReberegning = lagTrekk()
        val periodeForReberegning = grunnlagForReberegning.perioder.periode.single()
        val fagomraadeForReberegning = grunnlagForReberegning.fagomraader.fagomraade.single()
        listOf(
            "saldo endres" to grunnlagForReberegning.copy(belopSaldo = BigDecimal("200.00")),
            "saldo fjernes" to grunnlagForReberegning.copy(belopSaldo = null),
            "gyldig til-dato endres" to grunnlagForReberegning.copy(datoGyldigTom = LocalDate.of(2027, 12, 31)),
            "gyldig til-dato fjernes" to grunnlagForReberegning.copy(datoGyldigTom = null),
            "vedtaksstatus endres" to grunnlagForReberegning.copy(trekkstatus = "HVIL"),
            "periodens startdato endres" to grunnlagForReberegning.copy(perioder = Perioder(listOf(periodeForReberegning.copy(periodeFomDato = LocalDate.of(2026, 11, 2))))),
            "periodens sluttdato endres" to grunnlagForReberegning.copy(perioder = Perioder(listOf(periodeForReberegning.copy(periodeTomDato = LocalDate.of(2027, 1, 31))))),
            "periodens sats endres" to grunnlagForReberegning.copy(perioder = Perioder(listOf(periodeForReberegning.copy(sats = BigDecimal("200.00"))))),
            "periodens satstype endres" to grunnlagForReberegning.copy(kodeTrekkAlternativ = "LOPP"),
            "perioden feilregistreres" to grunnlagForReberegning.copy(perioder = Perioder(listOf(periodeForReberegning.copy(feilRegPeriode = "J")))),
            "en periode legges til" to
                grunnlagForReberegning.copy(perioder = Perioder(listOf(periodeForReberegning, periodeForReberegning.copy(periodeFomDato = LocalDate.of(2027, 1, 1), periodeTomDato = null)))),
            "alle perioder fjernes" to grunnlagForReberegning.copy(perioder = Perioder()),
            "fagområdet feilregistreres" to grunnlagForReberegning.copy(fagomraader = Fagomraader(listOf(fagomraadeForReberegning.copy(feilRegFagomraade = "J")))),
            "et fagområde legges til" to grunnlagForReberegning.copy(fagomraader = Fagomraader(listOf(fagomraadeForReberegning, fagomraadeForReberegning.copy(kodeFagomraade = "PEN")))),
            "alle fagområder fjernes" to grunnlagForReberegning.copy(fagomraader = Fagomraader()),
        ).forEach { (endring, endretTrekk) ->
            test("bestiller reberegning når bare $endring") {
                service.lagEllerOppdaterTrekkvedtak(grunnlagForReberegning)
                val opprinneligTidspunkt = settReberegningstidspunktTilFortid(grunnlagForReberegning)
                val opprinneligVedtak = hentVedtak(grunnlagForReberegning)

                service.lagEllerOppdaterTrekkvedtak(endretTrekk)

                val oppdatertVedtak = hentVedtak(endretTrekk)
                oppdatertVedtak.id shouldBe opprinneligVedtak.id
                oppdatertVedtak.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(opprinneligTidspunkt) shouldBe true
                oppdatertVedtak.belopSaldo shouldBe endretTrekk.belopSaldo
                oppdatertVedtak.gyldigTom shouldBe endretTrekk.datoGyldigTom
                oppdatertVedtak.trekkstatus.name shouldBe endretTrekk.trekkstatus
                oppdatertVedtak.trekkperioder.map { it.datoFom to it.datoTom }.toSet() shouldBe
                    endretTrekk.perioder.periode
                        .map { it.periodeFomDato to it.periodeTomDato }
                        .toSet()
                endretTrekk.perioder.periode.forEach { periode ->
                    val lagretPeriode = oppdatertVedtak.trekkperioder.single { it.datoFom == periode.periodeFomDato }
                    lagretPeriode.sats shouldBe periode.sats
                    lagretPeriode.satstype.name shouldBe endretTrekk.kodeTrekkAlternativ.takeLast(1)
                    lagretPeriode.feilReg shouldBe (periode.feilRegPeriode == "J")
                }
                oppdatertVedtak.fagomraader.associate { it.fagomraadeKode to it.aktiv } shouldBe
                    endretTrekk.fagomraader.fagomraade.associate { it.kodeFagomraade to (it.feilRegFagomraade == "N") }
            }
        }

        listOf(
            "åpen til lukket" to (null to LocalDate.of(2026, 12, 31)),
            "lukket til åpen" to (LocalDate.of(2026, 12, 31) to null),
        ).forEach { (endring, sluttdatoer) ->
            test("erstatter perioden fra $endring med samme startdato og bestiller reberegning") {
                val (opprinneligSluttdato, nySluttdato) = sluttdatoer
                val grunnlag = lagTrekk()
                val periode =
                    grunnlag.perioder.periode
                        .single()
                        .copy(periodeTomDato = opprinneligSluttdato)
                val opprinneligTrekk = grunnlag.copy(perioder = Perioder(listOf(periode)))
                service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
                val opprinneligTidspunkt = settReberegningstidspunktTilFortid(opprinneligTrekk)
                val opprinneligVedtak = hentVedtak(opprinneligTrekk)
                val endretTrekk = opprinneligTrekk.copy(perioder = Perioder(listOf(periode.copy(periodeTomDato = nySluttdato))))

                service.lagEllerOppdaterTrekkvedtak(endretTrekk)

                val oppdatertVedtak = hentVedtak(endretTrekk)
                val erstattetPeriode = oppdatertVedtak.trekkperioder.single()
                oppdatertVedtak.id shouldBe opprinneligVedtak.id
                erstattetPeriode shouldBe opprinneligVedtak.trekkperioder.single().copy(id = erstattetPeriode.id, datoTom = nySluttdato)
                oppdatertVedtak.fagomraader shouldBe opprinneligVedtak.fagomraader
                oppdatertVedtak.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(opprinneligTidspunkt) shouldBe true
                dataSource.rowCounts() shouldBe listOf(1, 1, 1, 0)
            }
        }

        test("endret satstype uten perioder bestiller ikke reberegning") {
            val opprinneligTrekk = lagTrekk().copy(perioder = Perioder())
            service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
            val opprinneligVedtak = hentVedtak(opprinneligTrekk)

            service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk.copy(kodeTrekkAlternativ = "LOPP"))

            val oppdatertVedtak = hentVedtak(opprinneligTrekk)
            oppdatertVedtak.kodeTrekkAlternativ shouldBe "LOPP"
            oppdatertVedtak.trekkperioder shouldBe emptyList()
            oppdatertVedtak.tidspktReberegnKvalifisert shouldBe opprinneligVedtak.tidspktReberegnKvalifisert
        }

        test("bestiller reberegning når den første perioden legges til") {
            val trekkUtenPerioder = lagTrekk().copy(perioder = Perioder())
            service.lagEllerOppdaterTrekkvedtak(trekkUtenPerioder)
            val opprinneligTidspunkt = settReberegningstidspunktTilFortid(trekkUtenPerioder)

            service.lagEllerOppdaterTrekkvedtak(lagTrekk())

            hentVedtak(lagTrekk()).trekkperioder.size shouldBe 1
            hentReberegningstidspunkt(lagTrekk()).shouldNotBeNull().isAfter(opprinneligTidspunkt) shouldBe true
        }

        test("fjerner gjeldende rader når neste fullstendige melding bare inneholder historiske rader") {
            val opprinneligTrekk = lagTrekk()
            service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
            val opprinneligTidspunkt = hentReberegningstidspunkt(opprinneligTrekk).shouldNotBeNull()
            val historiskTrekk =
                opprinneligTrekk.copy(
                    perioder = Perioder(opprinneligTrekk.perioder.periode.map { it.copy(lopenrPeriode = 1) }),
                    fagomraader = Fagomraader(opprinneligTrekk.fagomraader.fagomraade.map { it.copy(lopenrFagomraade = 1) }),
                )

            service.lagEllerOppdaterTrekkvedtak(historiskTrekk)

            val oppdatertVedtak = hentVedtak(opprinneligTrekk)
            oppdatertVedtak.trekkperioder shouldBe emptyList()
            oppdatertVedtak.fagomraader shouldBe emptyList()
            oppdatertVedtak.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(opprinneligTidspunkt) shouldBe true
        }

        test("godtar endret innhold med samme kildetidspunkt") {
            val opprinneligTrekk = lagTrekk()
            service.lagEllerOppdaterTrekkvedtak(opprinneligTrekk)
            val endretTrekk = opprinneligTrekk.copy(belopSaldo = BigDecimal("200.00"))

            service.lagEllerOppdaterTrekkvedtak(endretTrekk)

            hentVedtak(opprinneligTrekk).belopSaldo shouldBe BigDecimal("200.00")
        }

        test("lagrer ett bevis selv om samme melding behandles på nytt") {
            val trekk = lagTrekk()
            val bevis = """{"trekk":"testmelding"}"""
            service.lagreTrekkvedtakBevis(bevis, "ID:duplikat") shouldBe 1
            service.lagEllerOppdaterTrekkvedtak(trekk)
            val lagretVedtak = hentVedtak(trekk)

            service.lagreTrekkvedtakBevis(bevis, "ID:duplikat") shouldBe 0
            service.lagEllerOppdaterTrekkvedtak(trekk)

            val behandletVedtak = hentVedtak(trekk)
            behandletVedtak.mottatt.shouldNotBeNull().isAfter(lagretVedtak.mottatt.shouldNotBeNull()) shouldBe true
            behandletVedtak.copy(mottatt = lagretVedtak.mottatt) shouldBe lagretVedtak
            dataSource.history() shouldBe listOf(bevis)
            dataSource.rowCounts() shouldBe listOf(1, 1, 1, 1)
        }

        test("kan behandle en melding på nytt etter rollback selv om beviset allerede er lagret") {
            val trekk = lagTrekk()
            val periode = trekk.perioder.periode.single()
            val ugyldigTrekk = trekk.copy(perioder = Perioder(listOf(periode.copy(sats = BigDecimal("1000000000.00")))))
            service.lagreTrekkvedtakBevis("bevis", "ID:rollback")

            shouldThrow<PSQLException> { service.lagEllerOppdaterTrekkvedtak(ugyldigTrekk) }
            dataSource.rowCounts() shouldBe listOf(0, 0, 0, 1)
            service.lagEllerOppdaterTrekkvedtak(trekk)

            hentVedtak(trekk).trekkperioder.single().sats shouldBe BigDecimal("100.00")
            dataSource.history() shouldBe listOf("bevis")
        }

        test("bruker sist mottatte melding selv om kildetidspunktet er eldre") {
            val trekk = lagTrekk()
            service.lagEllerOppdaterTrekkvedtak(trekk)
            val eldre = trekk.copy(tidsPktReg = regTidspkt.plusHours(1), belopSaldo = BigDecimal("150.00"))
            val nyere = trekk.copy(tidsPktReg = regTidspkt.plusHours(2), belopSaldo = BigDecimal("200.00"))
            service.lagEllerOppdaterTrekkvedtak(nyere)
            val nyesteVedtak = hentVedtak(trekk)

            service.lagEllerOppdaterTrekkvedtak(eldre)

            val lagret = hentVedtak(trekk)
            lagret.id shouldBe nyesteVedtak.id
            lagret.tidspktReg shouldBe eldre.tidsPktReg
            lagret.belopSaldo shouldBe eldre.belopSaldo
            lagret.tidspktReberegnKvalifisert.shouldNotBeNull().isAfter(nyesteVedtak.tidspktReberegnKvalifisert.shouldNotBeNull()) shouldBe true
            dataSource.rowCounts() shouldBe listOf(1, 1, 1, 0)
        }

        listOf(
            "vintertid" to (LocalDateTime.of(2026, 1, 15, 12, 0) to Instant.parse("2026-01-15T11:00:00Z")),
            "sommertid" to (LocalDateTime.of(2026, 7, 15, 12, 0) to Instant.parse("2026-07-15T10:00:00Z")),
        ).forEach { (sesong, tidspunkt) ->
            test("tolker alle kildetidspunkter som Europe/Oslo ved $sesong uavhengig av databasens tidssone") {
                val (lokaltTidspunkt, forventetInstant) = tidspunkt
                val grunnlag = lagTrekk()
                val trekk =
                    grunnlag.copy(
                        tidsPktReg = lokaltTidspunkt,
                        perioder = Perioder(grunnlag.perioder.periode.map { it.copy(tidsPktRegPeriode = lokaltTidspunkt) }),
                        fagomraader = Fagomraader(grunnlag.fagomraader.fagomraade.map { it.copy(tidsPktRegFagomraade = lokaltTidspunkt) }),
                    )
                HikariDataSource(
                    HikariConfig().apply {
                        jdbcUrl = PostgresListener.container.jdbcUrl
                        username = PostgresListener.container.username
                        password = PostgresListener.container.password
                        minimumIdle = 0
                        maximumPoolSize = 1
                        connectionInitSql = "SET TIME ZONE 'America/New_York'"
                    },
                ).use { datakildeMedAnnenTidssone ->
                    val tjenesteMedAnnenTidssone = TrekkService(datakildeMedAnnenTidssone)
                    tjenesteMedAnnenTidssone.lagEllerOppdaterTrekkvedtak(trekk)

                    datakildeMedAnnenTidssone.transaction { transaksjon ->
                        transaksjon.single(queryOf("SELECT current_setting('TimeZone') AS tidssone")) { it.string("tidssone") } shouldBe "America/New_York"
                        listOf("trekkvedtak", "trekkperiode", "trekk_i_fagomraade").forEach { tabell ->
                            transaksjon.single(queryOf("SELECT tidspkt_reg FROM $tabell")) { it.instant("tidspkt_reg") } shouldBe forventetInstant
                        }
                        val lagret = repository.findByEksternTrekkId(42L, transaksjon).shouldNotBeNull()
                        lagret.tidspktReg shouldBe lokaltTidspunkt
                        lagret.trekkperioder.single().tidspktReg shouldBe lokaltTidspunkt
                        lagret.fagomraader.single().tidspktReg shouldBe lokaltTidspunkt
                    }
                }
            }
        }

        listOf(
            Triple(
                LocalDateTime.of(2026, 3, 29, 2, 30),
                Instant.parse("2026-03-29T01:30:00Z"),
                LocalDateTime.of(2026, 3, 29, 3, 30),
            ),
            Triple(
                LocalDateTime.of(2026, 10, 25, 2, 30),
                Instant.parse("2026-10-25T00:30:00Z"),
                LocalDateTime.of(2026, 10, 25, 2, 30),
            ),
        ).forEach { (tidspunkt, forventetInstant, forventetLokaltTidspunkt) ->
            test("godtar kildetidspunkter ved klokkestilling med standard Europe/Oslo-konvertering: $tidspunkt") {
                val grunnlag = lagTrekk()
                val trekk =
                    grunnlag.copy(
                        tidsPktReg = tidspunkt,
                        perioder = Perioder(grunnlag.perioder.periode.map { it.copy(tidsPktRegPeriode = tidspunkt) }),
                        fagomraader = Fagomraader(grunnlag.fagomraader.fagomraade.map { it.copy(tidsPktRegFagomraade = tidspunkt) }),
                    )

                service.lagEllerOppdaterTrekkvedtak(trekk)

                dataSource.transaction { transaksjon ->
                    listOf("trekkvedtak", "trekkperiode", "trekk_i_fagomraade").forEach { tabell ->
                        transaksjon.single(queryOf("SELECT tidspkt_reg FROM $tabell")) { it.instant("tidspkt_reg") } shouldBe forventetInstant
                    }
                }
                val lagret = hentVedtak(trekk)
                lagret.tidspktReg shouldBe forventetLokaltTidspunkt
                lagret.trekkperioder.single().tidspktReg shouldBe forventetLokaltTidspunkt
                lagret.fagomraader.single().tidspktReg shouldBe forventetLokaltTidspunkt

                service.lagEllerOppdaterTrekkvedtak(trekk)

                hentVedtak(trekk).tidspktReberegnKvalifisert shouldBe lagret.tidspktReberegnKvalifisert
                dataSource.rowCounts() shouldBe listOf(1, 1, 1, 0)
            }
        }

        listOf("LOPM", "SALP").forEach { alternativ ->
            test("bevarer trekkalternativ og feilregistreringsflagg ved konvertering for $alternativ") {
                val grunnlag = lagTrekk()
                val trekk =
                    grunnlag.copy(
                        kodeTrekkAlternativ = alternativ,
                        perioder = Perioder(grunnlag.perioder.periode.map { it.copy(feilRegPeriode = "J") }),
                        fagomraader = Fagomraader(grunnlag.fagomraader.fagomraade.map { it.copy(feilRegFagomraade = "J") }),
                    )
                service.lagEllerOppdaterTrekkvedtak(trekk)
                val lagret = hentVedtak(trekk)

                lagret.toTrekk() shouldBe trekk.copy(id = lagret.id.shouldNotBeNull().id)
            }
        }

        listOf("vedtak", "åpen periode", "lukket periode", "fagområde").forEach { radtype ->
            test("databasen avviser duplikat for $radtype") {
                val grunnlag = lagTrekk()
                val trekk = if (radtype == "åpen periode") grunnlag.copy(perioder = Perioder(grunnlag.perioder.periode.map { it.copy(periodeTomDato = null) })) else grunnlag
                service.lagEllerOppdaterTrekkvedtak(trekk)
                val lagret = hentVedtak(trekk)

                val feil =
                    shouldThrow<PSQLException> {
                        dataSource.transaction { transaksjon ->
                            when (radtype) {
                                "vedtak" -> repository.insertTrekkvedtak(trekk.toTrekkVedtak(), transaksjon)
                                "åpen periode", "lukket periode" -> TrekkperiodeRepository().insertTrekkperiode(lagret.trekkperioder.single(), transaksjon)
                                "fagområde" -> TrekkFagomraadeRepository().insertTrekkFagomraade(lagret.fagomraader.single(), transaksjon)
                            }
                        }
                    }

                feil.sqlState shouldBe "23505"
                dataSource.rowCounts() shouldBe listOf(1, 1, 1, 0)
            }
        }

        test("avviser oppdatering og sletting når en forventet rad mangler") {
            val trekk = lagTrekk()
            service.lagEllerOppdaterTrekkvedtak(trekk)
            val lagret = hentVedtak(trekk)
            val vedtaksId = lagret.id.shouldNotBeNull()
            val manglendePeriode = lagret.trekkperioder.single().copy(datoFom = LocalDate.of(2020, 1, 1))
            val manglendeFagomraade = lagret.fagomraader.single().copy(fagomraadeKode = "UKJENT")

            shouldThrow<IllegalStateException> {
                dataSource.transaction { repository.updateTrekkvedtak(TrekkvedtakId(999L), lagret, it) }
            }
            shouldThrow<IllegalStateException> {
                dataSource.transaction { repository.updateTrekkvedtakReberegningstidspkt(TrekkvedtakId(999L), it) }
            }
            shouldThrow<IllegalStateException> {
                dataSource.transaction { TrekkperiodeRepository().updateTrekkperiode(vedtaksId, manglendePeriode, it) }
            }
            shouldThrow<IllegalStateException> {
                dataSource.transaction { TrekkperiodeRepository().deleteByTrekkvedtakIdAndPeriode(vedtaksId, manglendePeriode, it) }
            }
            shouldThrow<IllegalStateException> {
                dataSource.transaction { TrekkFagomraadeRepository().updateTrekkFagomraade(vedtaksId, manglendeFagomraade, it) }
            }
            shouldThrow<IllegalStateException> {
                dataSource.transaction { TrekkFagomraadeRepository().deleteByTrekkvedtakIdAndFagomraadeKode(vedtaksId, "UKJENT", it) }
            }
            hentVedtak(trekk) shouldBe lagret
        }

        listOf(
            "manglende ekstern ID" to lagTrekk().copy(trekkvedtakId = null),
            "tom trekktype" to lagTrekk().copy(kodeTrekktype = " "),
            "tom debitor-ID" to lagTrekk().copy(debitorId = " "),
            "tom vedtaksbruker" to lagTrekk().copy(brukerId = " "),
            "feil lengde på trekkalternativet" to lagTrekk().copy(kodeTrekkAlternativ = "M"),
            "ugyldig satstype i trekkalternativet" to lagTrekk().copy(kodeTrekkAlternativ = "LOPX"),
            "ugyldig trekkstatus" to lagTrekk().copy(trekkstatus = "UKJENT"),
            "manglende sats" to lagTrekk().let { it.copy(perioder = Perioder(it.perioder.periode.map { periode -> periode.copy(sats = null) })) },
            "for mange desimaler" to lagTrekk().copy(belopSaldo = BigDecimal("100.001")),
            "for mange desimaler i satsen" to lagTrekk().let { it.copy(perioder = Perioder(it.perioder.periode.map { periode -> periode.copy(sats = BigDecimal("100.001")) })) },
            "tom periodebruker" to lagTrekk().let { it.copy(perioder = Perioder(it.perioder.periode.map { periode -> periode.copy(brukerIdPeriode = " ") })) },
            "tom fagområdekode" to lagTrekk().let { it.copy(fagomraader = Fagomraader(it.fagomraader.fagomraade.map { fagomraade -> fagomraade.copy(kodeFagomraade = " ") })) },
            "ugyldig periodeflagg" to lagTrekk().let { it.copy(perioder = Perioder(it.perioder.periode.map { periode -> periode.copy(feilRegPeriode = "?") })) },
            "ugyldig fagområdeflagg" to lagTrekk().let { it.copy(fagomraader = Fagomraader(it.fagomraader.fagomraade.map { fagomraade -> fagomraade.copy(feilRegFagomraade = "?") })) },
            "sluttdato før startdato" to lagTrekk().let { it.copy(perioder = Perioder(it.perioder.periode.map { periode -> periode.copy(periodeTomDato = LocalDate.of(2025, 1, 1)) })) },
        ).forEach { (feiltype, trekk) ->
            test("avviser $feiltype ved opprettelse og oppdatering") {
                shouldThrow<IllegalArgumentException> { service.lagEllerOppdaterTrekkvedtak(trekk) }
                dataSource.rowCounts() shouldBe listOf(0, 0, 0, 0)

                val gyldigTrekk = lagTrekk()
                service.lagEllerOppdaterTrekkvedtak(gyldigTrekk)
                val opprinneligVedtak = hentVedtak(gyldigTrekk)

                shouldThrow<IllegalArgumentException> { service.lagEllerOppdaterTrekkvedtak(trekk) }

                hentVedtak(gyldigTrekk) shouldBe opprinneligVedtak
                dataSource.rowCounts() shouldBe listOf(1, 1, 1, 0)
            }
        }
    })

private val regTidspkt = LocalDateTime.of(2026, 11, 23, 12, 0, 0)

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
                mutableListOf(
                    Periode(
                        periodeFomDato = LocalDate.of(2026, 11, 1),
                        periodeTomDato = LocalDate.of(2026, 12, 31),
                        sats = BigDecimal("100.00"),
                        lopenrPeriode = 9999,
                        feilRegPeriode = "N",
                        brukerIdPeriode = "brukerPeriode",
                        tidsPktRegPeriode = regTidspkt,
                    ),
                ),
            ),
        fagomraader =
            Fagomraader(
                mutableListOf(
                    Fagomraade(
                        kodeFagomraade = "AAP",
                        lopenrFagomraade = 9999,
                        feilRegFagomraade = "N",
                        tidsPktRegFagomraade = regTidspkt,
                    ),
                ),
            ),
    )

private fun DataSource.history(): List<String> =
    transaction { session ->
        session.list(queryOf("SELECT trekkvedtak FROM trekkvedtak_historikk ORDER BY id")) { it.string("trekkvedtak") }
    }

private fun DataSource.rowCounts(): List<Int> =
    transaction { session ->
        session
            .single(
                queryOf(
                    """
                    SELECT (SELECT COUNT(*) FROM trekkvedtak) AS vedtak,
                           (SELECT COUNT(*) FROM trekkperiode) AS perioder,
                           (SELECT COUNT(*) FROM trekk_i_fagomraade) AS fagomraader,
                           (SELECT COUNT(*) FROM trekkvedtak_historikk) AS historikk
                    """.trimIndent(),
                ),
            ) {
                listOf(it.int("vedtak"), it.int("perioder"), it.int("fagomraader"), it.int("historikk"))
            }.shouldNotBeNull()
    }
