package no.nav.utbetaling.beregning.trekk

import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import javax.sql.DataSource

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

import no.nav.utbetaling.beregning.trekk.api.TrekkFagomraadeResponse
import no.nav.utbetaling.beregning.trekk.api.TrekkperiodeResponse
import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.TrekkFagomraade
import no.nav.utbetaling.beregning.trekk.domain.Trekkperiode
import no.nav.utbetaling.beregning.trekk.domain.Trekkstatus
import no.nav.utbetaling.beregning.trekk.domain.Trekkvedtak
import no.nav.utbetaling.beregning.trekk.listener.PostgresListener
import no.nav.utbetaling.beregning.trekk.repository.TrekkFagomraadeRepository
import no.nav.utbetaling.beregning.trekk.repository.TrekkperiodeRepository
import no.nav.utbetaling.beregning.trekk.repository.TrekkvedtakRepository
import no.nav.utbetaling.beregning.trekk.utils.SqlUtils.transaction

internal class TrekkOppslagTest :
    FunSpec({
        extensions(PostgresListener)

        test("returnerer tom liste når debitoren ikke har vedtak") {
            val dataSource = PostgresListener.dataSource
            val service = TrekkService(dataSource, clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneId.of("Europe/Oslo")))

            service.hentTrekkForBruker("syntetisk-fodselsnummer-uten-vedtak") shouldBe emptyList()
        }

        test("beholder gjeldende vedtak med periode uten fagområder") {
            val dataSource = PostgresListener.dataSource
            val idag = LocalDate.of(2026, 12, 1)
            val service = TrekkService(dataSource, clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneId.of("Europe/Oslo")))
            val bruker = "syntetisk-fodselsnummer-uten-fagomraader"

            dataSource.lagreOppslagVedtak(
                eksternTrekkId = 89999,
                debitorId = bruker,
                perioder = listOf(TestTrekkperiode(idag, null)),
            )

            val vedtak = service.hentTrekkForBruker(bruker)

            vedtak.map { it.eksternTrekkId } shouldContainExactly listOf(89999)
            vedtak.single().trekkperioder shouldBe listOf(TrekkperiodeResponse(idag, null, BigDecimal("100.00"), "M"))
            vedtak.single().fagomraader shouldBe emptyList()
        }

        test("henter alle gjeldende vedtak for brukeren med aktive perioder") {
            val dataSource = PostgresListener.dataSource
            val idag = LocalDate.of(2026, 12, 1)
            val service = TrekkService(dataSource, clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneId.of("Europe/Oslo")))
            val bruker = "syntetisk-fodselsnummer-bruker-a"

            dataSource.lagreOppslagVedtak(
                eksternTrekkId = 90001,
                debitorId = bruker,
                gyldigTom = idag,
                perioder =
                    listOf(
                        TestTrekkperiode(idag, idag),
                        TestTrekkperiode(idag.minusDays(1), idag),
                        TestTrekkperiode(idag.minusDays(2), idag.minusDays(1)),
                        TestTrekkperiode(idag.plusDays(1), null),
                    ),
                fagomraader = listOf("AAP", "PEN"),
            )
            dataSource.lagreOppslagVedtak(
                eksternTrekkId = 90002,
                debitorId = bruker,
                gyldigTom = null,
                perioder = listOf(TestTrekkperiode(idag.minusDays(1), null), TestTrekkperiode(idag, idag.plusDays(1))),
                fagomraader = listOf("UFOR"),
            )
            dataSource.lagreOppslagVedtak(
                eksternTrekkId = 90003,
                debitorId = bruker,
                perioder = listOf(TestTrekkperiode(idag.minusDays(3), idag.minusDays(1))),
            )
            dataSource.lagreOppslagVedtak(
                eksternTrekkId = 90004,
                debitorId = bruker,
                perioder = listOf(TestTrekkperiode(idag.plusDays(1), null)),
            )
            dataSource.lagreOppslagVedtak(
                eksternTrekkId = 90005,
                debitorId = bruker,
                gyldigTom = idag.minusDays(1),
                perioder = listOf(TestTrekkperiode(idag, null)),
            )
            dataSource.lagreOppslagVedtak(
                eksternTrekkId = 90006,
                debitorId = bruker,
                trekkstatus = Trekkstatus.HVIL,
                perioder = listOf(TestTrekkperiode(idag, null)),
            )
            dataSource.lagreOppslagVedtak(
                eksternTrekkId = 90007,
                debitorId = "syntetisk-fodselsnummer-bruker-b",
                perioder = listOf(TestTrekkperiode(idag, null)),
            )
            dataSource.lagreOppslagVedtak(eksternTrekkId = 90008, debitorId = bruker)

            val vedtak = service.hentTrekkForBruker(bruker)

            vedtak.map { it.eksternTrekkId } shouldContainExactly listOf(90001, 90002)
            vedtak[0].gyldigTom shouldBe idag
            vedtak[0].trekkperioder shouldContainExactly
                listOf(
                    TrekkperiodeResponse(idag, idag, BigDecimal("100.00"), "M"),
                    TrekkperiodeResponse(idag.minusDays(1), idag, BigDecimal("100.00"), "M"),
                )
            vedtak[0].fagomraader shouldContainExactly listOf(TrekkFagomraadeResponse("AAP"), TrekkFagomraadeResponse("PEN"))
            vedtak[1].gyldigTom shouldBe null
            vedtak[1].trekkperioder.map { it.datoFom } shouldContainExactly listOf(idag.minusDays(1), idag)
            vedtak[1].fagomraader shouldBe listOf(TrekkFagomraadeResponse("UFOR"))
        }
    })

private data class TestTrekkperiode(
    val datoFom: LocalDate,
    val datoTom: LocalDate?,
)

private fun DataSource.lagreOppslagVedtak(
    eksternTrekkId: Long,
    debitorId: String,
    trekkstatus: Trekkstatus = Trekkstatus.LOPE,
    gyldigTom: LocalDate? = null,
    perioder: List<TestTrekkperiode> = emptyList(),
    fagomraader: List<String> = emptyList(),
) {
    transaction(readOnly = false) { session ->
        val vedtakId =
            checkNotNull(
                TrekkvedtakRepository().insertTrekkvedtak(
                    Trekkvedtak(
                        eksternTrekkId = eksternTrekkId,
                        trekktypeKode = "TEST",
                        kodeTrekkAlternativ = "LOPM",
                        gyldigTom = gyldigTom,
                        ansvarligEnhet = "syntetisk-enhet",
                        debitorId = debitorId,
                        trekkstatus = trekkstatus,
                        bruker = "syntetisk-bruker",
                        tidspktReg = LocalDateTime.of(2026, 1, 1, 12, 0),
                    ),
                    session,
                ),
            )

        perioder.forEach { periode ->
            TrekkperiodeRepository().insertTrekkperiode(
                Trekkperiode(
                    trekkvedtakId = vedtakId,
                    datoFom = periode.datoFom,
                    datoTom = periode.datoTom,
                    sats = BigDecimal("100.00"),
                    satstype = SatsType.M,
                    bruker = "syntetisk-bruker",
                    tidspktReg = LocalDateTime.of(2026, 1, 1, 12, 0),
                ),
                session,
            )
        }
        fagomraader.forEach { kode ->
            TrekkFagomraadeRepository().insertTrekkFagomraade(
                TrekkFagomraade(
                    trekkvedtakId = vedtakId,
                    fagomraadeKode = kode,
                    tidspktReg = LocalDateTime.of(2026, 1, 1, 12, 0),
                ),
                session,
            )
        }
    }
}
