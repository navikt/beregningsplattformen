package no.nav.utbetaling.beregning.trekk.repository

import java.time.LocalDate

import kotliquery.Row
import kotliquery.TransactionalSession
import kotliquery.queryOf

import no.nav.utbetaling.beregning.trekk.domain.SatsType
import no.nav.utbetaling.beregning.trekk.domain.TrekkFagomraade
import no.nav.utbetaling.beregning.trekk.domain.TrekkFagomraadeId
import no.nav.utbetaling.beregning.trekk.domain.Trekkperiode
import no.nav.utbetaling.beregning.trekk.domain.TrekkperiodeId
import no.nav.utbetaling.beregning.trekk.domain.Trekkstatus
import no.nav.utbetaling.beregning.trekk.domain.Trekkvedtak
import no.nav.utbetaling.beregning.trekk.domain.TrekkvedtakId
import no.nav.utbetaling.beregning.trekk.utils.oppdragTidspunkt
import no.nav.utbetaling.beregning.trekk.utils.oppdragTidssone

class TrekkvedtakRepository {
    fun findGjeldendeForDebitor(
        debitorId: String,
        dato: LocalDate,
        session: TransactionalSession,
    ): List<Trekkvedtak> {
        val vedtak = linkedMapOf<Long, Trekkvedtak>()
        val perioder = mutableMapOf<Long, LinkedHashMap<Long, Trekkperiode>>()
        val fagomraader = mutableMapOf<Long, LinkedHashMap<Long, TrekkFagomraade>>()
// som om det blir penere å splitte i 3 spørringer.
        session.list(
            queryOf(
                """
                SELECT tv.*,
                       tp.id AS oppslag_periode_id,
                       tp.dato_fom AS oppslag_periode_dato_fom,
                       tp.dato_tom AS oppslag_periode_dato_tom,
                       tp.sats AS oppslag_periode_sats,
                       tp.satstype AS oppslag_periode_satstype,
                       tp.bruker AS oppslag_periode_bruker,
                       tp.tidspkt_reg AS oppslag_periode_tidspkt_reg,
                       tif.id AS oppslag_fagomraade_id,
                       tif.fagomraade_kode AS oppslag_fagomraade_kode,
                       tif.tidspkt_reg AS oppslag_fagomraade_tidspkt_reg
                FROM trekkvedtak tv
                JOIN trekkperiode tp ON tp.trekkvedtak_id = tv.id
                LEFT JOIN trekk_i_fagomraade tif ON tif.trekkvedtak_id = tv.id
                WHERE tv.debitor_id = :debitorId
                  AND tv.trekkstatus = 'LOPE'
                  AND (tv.gyldig_tom IS NULL OR tv.gyldig_tom >= :dato)
                  AND tp.dato_fom <= :dato
                  AND (tp.dato_tom IS NULL OR tp.dato_tom >= :dato)
                ORDER BY tv.id, tp.id, tif.id
                """.trimIndent(),
                mapOf("debitorId" to debitorId, "dato" to dato),
            ),
        ) { row ->
            val trekkvedtak = row.tilTrekkvedtak()
            val trekkvedtakId = checkNotNull(trekkvedtak.id).id
            vedtak.putIfAbsent(trekkvedtakId, trekkvedtak)

            val periode = row.tilOppslagTrekkperiode(trekkvedtakId)
            perioder.getOrPut(trekkvedtakId) { linkedMapOf() }.putIfAbsent(checkNotNull(periode.id).id, periode)

            row.longOrNull("oppslag_fagomraade_id")?.let { fagomraadeId ->
                fagomraader
                    .getOrPut(trekkvedtakId) { linkedMapOf() }
                    .putIfAbsent(fagomraadeId, row.tilOppslagTrekkFagomraade(trekkvedtakId, fagomraadeId))
            }
        }

        return vedtak.map { (id, trekkvedtak) ->
            trekkvedtak.copy(
                trekkperioder = perioder[id]?.values?.toList().orEmpty(),
                fagomraader = fagomraader[id]?.values?.toList().orEmpty(),
            )
        }
    }

    fun existsByOsId(
        eksternTrekkId: Long,
        session: TransactionalSession,
    ): Boolean =
        session.single(
            queryOf(
                """
                SELECT 1
                FROM trekkvedtak
                WHERE ekstern_trekk_id = :eksternTrekkId
                """.trimIndent(),
                mapOf("eksternTrekkId" to eksternTrekkId),
            ),
        ) { 1 } != null

    fun findByEksternTrekkId(
        eksternTrekkId: Long,
        session: TransactionalSession,
    ): Trekkvedtak? {
        val vedtak =
            session.single(
                queryOf(
                    """
                    SELECT id, ekstern_trekk_id, trekktype, trekkalternativ, kreditor_tss_id,
                           kreditor_trekk_id, kreditor_ref, belop_saldo, kreditor_kid,
                           gyldig_tom, ansv_enhet, debitor_id, dato_pri_fom, kilde,
                           trekkstatus, bruker, tidspkt_reg, mottatt, tidspkt_reberegn_kvalifisert
                    FROM trekkvedtak
                    WHERE ekstern_trekk_id = :eksternTrekkId
                    """.trimIndent(),
                    mapOf("eksternTrekkId" to eksternTrekkId),
                ),
            ) { row -> row.tilTrekkvedtak() } ?: return null
        val trekkvedtakId = checkNotNull(vedtak.id)
        return vedtak.copy(
            fagomraader = findFagomraadeByTrekkvedtakId(trekkvedtakId, session),
            trekkperioder = findTrekkperioderByTrekkvedtakId(trekkvedtakId, session),
        )
    }

    private fun findFagomraadeByTrekkvedtakId(
        trekkId: TrekkvedtakId,
        session: TransactionalSession,
    ): List<TrekkFagomraade> =
        session.list(
            queryOf(
                """
                SELECT id, trekkvedtak_id, fagomraade_kode, tidspkt_reg
                FROM trekk_i_fagomraade
                WHERE trekkvedtak_id = :trekkvedtakId
                """.trimIndent(),
                mapOf("trekkvedtakId" to trekkId.id),
            ),
        ) { row -> row.tilTrekkFagomraade() }

    private fun findTrekkperioderByTrekkvedtakId(
        trekkId: TrekkvedtakId,
        session: TransactionalSession,
    ): List<Trekkperiode> =
        session.list(
            queryOf(
                """
                SELECT id, trekkvedtak_id, dato_fom, dato_tom, sats, satstype, bruker, tidspkt_reg
                FROM trekkperiode
                WHERE trekkvedtak_id = :trekkvedtakId
                """.trimIndent(),
                mapOf("trekkvedtakId" to trekkId.id),
            ),
        ) { row -> row.tilTrekkperiode() }

    fun insertTrekkvedtak(
        trekkvedtak: Trekkvedtak,
        session: TransactionalSession,
    ): Long? {
        val params = trekkvedtak.parametre()
        val id =
            session.updateAndReturnGeneratedKey(
                queryOf(
                    """
                    INSERT INTO trekkvedtak (
                    ekstern_trekk_id,
                    trekktype,
                    trekkalternativ,
                    kreditor_tss_id,
                    kreditor_trekk_id,
                    kreditor_ref,
                    belop_saldo,
                    kreditor_kid,
                    gyldig_tom,
                    ansv_enhet,
                    debitor_id,
                    dato_pri_fom,
                    kilde,
                    trekkstatus,
                    bruker,
                    tidspkt_reg,
                    mottatt,
                    tidspkt_reberegn_kvalifisert)
                    VALUES (:eksternTrekkId, :trekktypeKode, :trekkalternativ, :kreditorIdTss, :kreditorTrekkId, :kreditorRef, :belopSaldo, :kreditorKid, :gyldigTom, :ansvarligEnhet, :debitorId, :datoPriFom, :kilde, :trekkstatus, :bruker, :tidspktReg, clock_timestamp(), clock_timestamp())
                    """.trimIndent(),
                    params,
                ),
            )
        return id
    }

    fun updateTrekkvedtak(
        trekkvedtakId: TrekkvedtakId,
        endretTrekkvedtak: Trekkvedtak,
        session: TransactionalSession,
    ) {
        val params =
            endretTrekkvedtak.parametre() + ("trekkvedtakId" to trekkvedtakId.id)
        val antall =
            session.update(
                queryOf(
                    """
                    UPDATE trekkvedtak
                    SET ekstern_trekk_id = :eksternTrekkId,
                        trekktype = :trekktypeKode,
                        trekkalternativ = :trekkalternativ,
                        kreditor_tss_id = :kreditorIdTss,
                        kreditor_trekk_id = :kreditorTrekkId,
                        kreditor_ref = :kreditorRef,
                        belop_saldo = :belopSaldo,
                        kreditor_kid = :kreditorKid,
                        gyldig_tom = :gyldigTom,
                        ansv_enhet = :ansvarligEnhet,
                        debitor_id = :debitorId,
                        dato_pri_fom = :datoPriFom,
                        kilde = :kilde,
                        trekkstatus = :trekkstatus,
                        bruker = :bruker,
                        tidspkt_reg = :tidspktReg,
                        mottatt = clock_timestamp()
                    WHERE id = :trekkvedtakId
                    """.trimIndent(),
                    params,
                ),
            )
        check(antall == 1) { "Forventet å oppdatere ett trekkvedtak, oppdaterte $antall" }
    }

    fun updateTrekkvedtakReberegningstidspkt(
        trekkvedtakId: TrekkvedtakId,
        session: TransactionalSession,
    ) {
        val antall =
            session.update(
                queryOf(
                    """
                    UPDATE trekkvedtak
                    SET tidspkt_reberegn_kvalifisert = clock_timestamp()
                    WHERE id = :trekkvedtakId
                    """.trimIndent(),
                    mapOf("trekkvedtakId" to trekkvedtakId.id),
                ),
            )
        check(antall == 1) { "Forventet å oppdatere ett reberegningstidspunkt, oppdaterte $antall" }
    }

    private fun Trekkvedtak.parametre(): Map<String, Any?> =
        mapOf(
            "eksternTrekkId" to eksternTrekkId,
            "trekktypeKode" to trekktypeKode,
            "trekkalternativ" to kodeTrekkAlternativ,
            "kreditorIdTss" to kreditorIdTss,
            "kreditorTrekkId" to kreditorTrekkId,
            "kreditorRef" to kreditorRef,
            "belopSaldo" to belopSaldo,
            "kreditorKid" to kreditorKid,
            "gyldigTom" to gyldigTom,
            "ansvarligEnhet" to ansvarligEnhet,
            "debitorId" to debitorId,
            "datoPriFom" to datoPriFom,
            "kilde" to kilde,
            "trekkstatus" to trekkstatus.name,
            "bruker" to bruker,
            "tidspktReg" to tidspktReg.atZone(oppdragTidssone).toOffsetDateTime(),
        )

    private fun Row.tilTrekkperiode(): Trekkperiode =
        Trekkperiode(
            id = TrekkperiodeId(long("id")),
            trekkvedtakId = long("trekkvedtak_id"),
            datoFom = localDate("dato_fom"),
            datoTom = localDateOrNull("dato_tom"),
            sats = bigDecimal("sats"),
            satstype = SatsType.valueOf(string("satstype")),
            bruker = string("bruker"),
            tidspktReg = oppdragTidspunkt("tidspkt_reg"),
        )

    private fun Row.tilOppslagTrekkperiode(trekkvedtakId: Long): Trekkperiode =
        Trekkperiode(
            id = TrekkperiodeId(long("oppslag_periode_id")),
            trekkvedtakId = trekkvedtakId,
            datoFom = localDate("oppslag_periode_dato_fom"),
            datoTom = localDateOrNull("oppslag_periode_dato_tom"),
            sats = bigDecimal("oppslag_periode_sats"),
            satstype = SatsType.valueOf(string("oppslag_periode_satstype")),
            bruker = string("oppslag_periode_bruker"),
            tidspktReg = oppdragTidspunkt("oppslag_periode_tidspkt_reg"),
        )

    private fun Row.tilOppslagTrekkFagomraade(
        trekkvedtakId: Long,
        fagomraadeId: Long,
    ): TrekkFagomraade =
        TrekkFagomraade(
            id = TrekkFagomraadeId(fagomraadeId),
            trekkvedtakId = trekkvedtakId,
            fagomraadeKode = string("oppslag_fagomraade_kode"),
            tidspktReg = oppdragTidspunkt("oppslag_fagomraade_tidspkt_reg"),
        )

    private fun Row.tilTrekkFagomraade(): TrekkFagomraade =
        TrekkFagomraade(
            id = TrekkFagomraadeId(long("id")),
            trekkvedtakId = long("trekkvedtak_id"),
            fagomraadeKode = string("fagomraade_kode"),
            tidspktReg = oppdragTidspunkt("tidspkt_reg"),
        )

    private fun Row.tilTrekkvedtak(): Trekkvedtak =
        Trekkvedtak(
            id = TrekkvedtakId(long("id")),
            eksternTrekkId = long("ekstern_trekk_id"),
            trekktypeKode = string("trekktype"),
            kodeTrekkAlternativ = string("trekkalternativ"),
            kreditorIdTss = stringOrNull("kreditor_tss_id"),
            kreditorTrekkId = stringOrNull("kreditor_trekk_id"),
            kreditorRef = stringOrNull("kreditor_ref"),
            belopSaldo = bigDecimalOrNull("belop_saldo"),
            kreditorKid = stringOrNull("kreditor_kid"),
            gyldigTom = localDateOrNull("gyldig_tom"),
            ansvarligEnhet = string("ansv_enhet"),
            debitorId = string("debitor_id"),
            datoPriFom = localDateOrNull("dato_pri_fom"),
            kilde = stringOrNull("kilde"),
            trekkstatus = Trekkstatus.fromString(string("trekkstatus")),
            bruker = string("bruker"),
            tidspktReg = oppdragTidspunkt("tidspkt_reg"),
            mottatt = instant("mottatt"),
            tidspktReberegnKvalifisert = instant("tidspkt_reberegn_kvalifisert"),
        )
}
