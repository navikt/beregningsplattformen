package apps.trekk

import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import javax.sql.DataSource

import apps.trekk.api.TrekkFagomraadeResponse
import apps.trekk.api.TrekkperiodeResponse
import apps.trekk.domain.SatsType
import apps.trekk.domain.TrekkFagomraade
import apps.trekk.domain.Trekkperiode
import apps.trekk.domain.Trekkstatus
import apps.trekk.domain.Trekkvedtak
import apps.trekk.listener.PostgresListener
import apps.trekk.repository.TrekkFagomraadeRepository
import apps.trekk.repository.TrekkperiodeRepository
import apps.trekk.repository.TrekkvedtakRepository
import apps.trekk.utils.SqlUtils.transaction
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

internal class TrekkOppslagTest :
    FunSpec({
        extensions(PostgresListener)

        listOf(null, LocalDate.of(2026, 12, 1)).forEach { dato ->
            test("filtrerer perioder på sluttdato bare når dato er angitt: $dato") {
                val dataSource = PostgresListener.dataSource
                val idag = LocalDate.of(2026, 12, 1)
                val bruker = "syntetisk-debitor-periodefilter"
                val perioder =
                    listOf(
                        TestTrekkperiode(idag.minusDays(3), idag.minusDays(1)),
                        TestTrekkperiode(idag.minusDays(2), idag),
                        TestTrekkperiode(idag.minusDays(1), idag.plusDays(1)),
                        TestTrekkperiode(idag, null),
                    )
                dataSource.lagreOppslagVedtak(
                    eksternTrekkId = 92001,
                    debitorId = bruker,
                    perioder = perioder,
                )
                dataSource.lagreOppslagVedtak(
                    eksternTrekkId = 92002,
                    debitorId = bruker,
                    perioder = listOf(TestTrekkperiode(idag.minusDays(4), idag.minusDays(1))),
                )

                val vedtak =
                    dataSource.transaction(readOnly = true) { handle ->
                        TrekkvedtakRepository().findGjeldendeForDebitor(bruker, dato, handle)
                    }

                vedtak.map { it.eksternTrekkId } shouldContainExactly
                    if (dato == null) listOf(92001L, 92002L) else listOf(92001L)
                vedtak.first().trekkperioder.map { TestTrekkperiode(it.datoFom, it.datoTom) } shouldContainExactly
                    if (dato == null) perioder else perioder.drop(1)
            }

            test("filtrerer vedtak på gyldighet bare når dato er angitt: $dato") {
                val dataSource = PostgresListener.dataSource
                val idag = LocalDate.of(2026, 12, 1)
                val bruker = "syntetisk-debitor-datofilter"
                listOf(idag.minusDays(1), idag, idag.plusDays(1), null).forEachIndexed { indeks, gyldigTom ->
                    dataSource.lagreOppslagVedtak(
                        eksternTrekkId = 91001L + indeks,
                        debitorId = bruker,
                        gyldigTom = gyldigTom,
                        perioder = listOf(TestTrekkperiode(idag, null)),
                    )
                }
                dataSource.lagreOppslagVedtak(
                    eksternTrekkId = 91005,
                    debitorId = bruker,
                    trekkstatus = Trekkstatus.HVIL,
                    perioder = listOf(TestTrekkperiode(idag, null)),
                )
                dataSource.lagreOppslagVedtak(
                    eksternTrekkId = 91006,
                    debitorId = "annen-syntetisk-debitor",
                    perioder = listOf(TestTrekkperiode(idag, null)),
                )

                val vedtak =
                    dataSource.transaction(readOnly = true) { handle ->
                        TrekkvedtakRepository().findGjeldendeForDebitor(bruker, dato, handle)
                    }

                vedtak.map { it.eksternTrekkId } shouldContainExactly
                    if (dato == null) listOf(91001L, 91002L, 91003L, 91004L) else listOf(91002L, 91003L, 91004L)
            }
        }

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

        test("henter gjeldende vedtak for brukeren med perioder som inkluderer fra-datoen") {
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

            val vedtak = service.hentTrekkForBruker(bruker, fom = idag)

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
