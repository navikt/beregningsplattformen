package no.nav.utbetaling.beregning.trekk

import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import javax.sql.DataSource

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import libs.kotlinx.KotlinxJson

import no.nav.utbetaling.beregning.trekk.api.TrekkFagomraadeResponse
import no.nav.utbetaling.beregning.trekk.api.TrekkOppslagRequest
import no.nav.utbetaling.beregning.trekk.api.TrekkVedtakResponse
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
            vedtak[0].trekkperioder shouldBe listOf(TrekkperiodeResponse(idag, idag, BigDecimal("100.00"), "M"))
            vedtak[0].fagomraader shouldContainExactly listOf(TrekkFagomraadeResponse("AAP"), TrekkFagomraadeResponse("PEN"))
            vedtak[1].gyldigTom shouldBe null
            vedtak[1].trekkperioder.map { it.datoFom } shouldContainExactly listOf(idag.minusDays(1), idag)
            vedtak[1].fagomraader shouldBe listOf(TrekkFagomraadeResponse("UFOR"))
        }

        test("request og respons serialiseres med bare feltene for oppslaget") {
            val request = TrekkOppslagRequest("syntetisk-fodselsnummer")
            val serializedRequest = KotlinxJson.encodeToString(TrekkOppslagRequest.serializer(), request)

            KotlinxJson.decodeFromString(TrekkOppslagRequest.serializer(), serializedRequest) shouldBe request
            KotlinxJson.parseToJsonElement(serializedRequest).jsonObject.keys shouldBe setOf("fodselsnummer")

            val dato = LocalDate.of(2026, 12, 1)
            val response =
                TrekkVedtakResponse(
                    id = 1,
                    eksternTrekkId = 2,
                    trekktypeKode = "TEST",
                    belopSaldo = BigDecimal("100.00"),
                    gyldigTom = dato,
                    datoPriFom = dato,
                    trekkperioder = listOf(TrekkperiodeResponse(dato, null, BigDecimal("10.00"), "M")),
                    fagomraader = listOf(TrekkFagomraadeResponse("AAP")),
                )
            val serializedResponse = KotlinxJson.encodeToString(TrekkVedtakResponse.serializer(), response)
            val responseJson =
                kotlinx.serialization.json.Json
                    .parseToJsonElement(serializedResponse)
                    .jsonObject

            responseJson.keys shouldBe
                setOf("id", "eksternTrekkId", "trekktypeKode", "belopSaldo", "gyldigTom", "datoPriFom", "trekkperioder", "fagomraader")
            responseJson
                .getValue("trekkperioder")
                .jsonArray
                .single()
                .jsonObject.keys shouldBe setOf("datoFom", "datoTom", "sats", "satstype")
            responseJson
                .getValue("fagomraader")
                .jsonArray
                .single()
                .jsonObject.keys shouldBe setOf("kode")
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
    transaction { session ->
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
