package no.nav.utbetaling.beregning.trekk.repository

import java.sql.ResultSet
import java.time.LocalDate
import java.time.OffsetDateTime

import org.jdbi.v3.core.Handle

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
        session: Handle,
    ): List<Trekkvedtak> {
        val vedtak = linkedMapOf<Long, Trekkvedtak>()
        val perioder = mutableMapOf<Long, LinkedHashMap<Long, Trekkperiode>>()
        val fagomraader = mutableMapOf<Long, LinkedHashMap<Long, TrekkFagomraade>>()
// som om det blir penere å splitte i 3 spørringer.
        session
            .createQuery(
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
            ).bindMap(mapOf("debitorId" to debitorId, "dato" to dato))
            .map { row, _ ->
                val trekkvedtak = row.tilTrekkvedtak()
                val trekkvedtakId = checkNotNull(trekkvedtak.id).id
                vedtak.putIfAbsent(trekkvedtakId, trekkvedtak)

                val periode = row.tilOppslagTrekkperiode(trekkvedtakId)
                perioder.getOrPut(trekkvedtakId) { linkedMapOf() }.putIfAbsent(checkNotNull(periode.id).id, periode)

                row.getObject("oppslag_fagomraade_id", Long::class.javaObjectType)?.let { fagomraadeId ->
                    fagomraader
                        .getOrPut(trekkvedtakId) { linkedMapOf() }
                        .putIfAbsent(fagomraadeId, row.tilOppslagTrekkFagomraade(trekkvedtakId, fagomraadeId))
                }
                Unit
            }.list()

        return vedtak.map { (id, trekkvedtak) ->
            trekkvedtak.copy(
                trekkperioder = perioder[id]?.values?.toList().orEmpty(),
                fagomraader = fagomraader[id]?.values?.toList().orEmpty(),
            )
        }
    }

    fun existsByOsId(
        eksternTrekkId: Long,
        session: Handle,
    ): Boolean =
        session
            .createQuery(
                """
                SELECT 1
                FROM trekkvedtak
                WHERE ekstern_trekk_id = :eksternTrekkId
                """.trimIndent(),
            ).bind("eksternTrekkId", eksternTrekkId)
            .mapTo(Int::class.javaObjectType)
            .findOne()
            .isPresent

    fun findByEksternTrekkId(
        eksternTrekkId: Long,
        session: Handle,
    ): Trekkvedtak? {
        val vedtak =
            session
                .createQuery(
                    """
                    SELECT id, ekstern_trekk_id, trekktype, trekkalternativ, kreditor_tss_id,
                           kreditor_trekk_id, kreditor_ref, belop_saldo, kreditor_kid,
                           gyldig_tom, ansv_enhet, debitor_id, dato_pri_fom, kilde,
                           trekkstatus, bruker, tidspkt_reg, mottatt, tidspkt_reberegn_kvalifisert
                    FROM trekkvedtak
                    WHERE ekstern_trekk_id = :eksternTrekkId
                    """.trimIndent(),
                ).bind("eksternTrekkId", eksternTrekkId)
                .map { row, _ -> row.tilTrekkvedtak() }
                .findOne()
                .orElse(null) ?: return null
        val trekkvedtakId = checkNotNull(vedtak.id)
        return vedtak.copy(
            fagomraader = findFagomraadeByTrekkvedtakId(trekkvedtakId, session),
            trekkperioder = findTrekkperioderByTrekkvedtakId(trekkvedtakId, session),
        )
    }

    private fun findFagomraadeByTrekkvedtakId(
        trekkId: TrekkvedtakId,
        session: Handle,
    ): List<TrekkFagomraade> =
        session
            .createQuery(
                """
                SELECT id, trekkvedtak_id, fagomraade_kode, tidspkt_reg
                FROM trekk_i_fagomraade
                WHERE trekkvedtak_id = :trekkvedtakId
                """.trimIndent(),
            ).bind("trekkvedtakId", trekkId.id)
            .map { row, _ -> row.tilTrekkFagomraade() }
            .list()

    private fun findTrekkperioderByTrekkvedtakId(
        trekkId: TrekkvedtakId,
        session: Handle,
    ): List<Trekkperiode> =
        session
            .createQuery(
                """
                SELECT id, trekkvedtak_id, dato_fom, dato_tom, sats, satstype, bruker, tidspkt_reg
                FROM trekkperiode
                WHERE trekkvedtak_id = :trekkvedtakId
                """.trimIndent(),
            ).bind("trekkvedtakId", trekkId.id)
            .map { row, _ -> row.tilTrekkperiode() }
            .list()

    fun insertTrekkvedtak(
        trekkvedtak: Trekkvedtak,
        session: Handle,
    ): Long? {
        val params = trekkvedtak.parametre()
        val id =
            session
                .createUpdate(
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
                ).bindMap(params)
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long::class.javaObjectType)
                .findOne()
                .orElse(null)
        return id
    }

    fun updateTrekkvedtak(
        trekkvedtakId: TrekkvedtakId,
        endretTrekkvedtak: Trekkvedtak,
        session: Handle,
    ) {
        val params =
            endretTrekkvedtak.parametre() + ("trekkvedtakId" to trekkvedtakId.id)
        val antall =
            session
                .createUpdate(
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
                ).bindMap(params)
                .execute()
        check(antall == 1) { "Forventet å oppdatere ett trekkvedtak, oppdaterte $antall" }
    }

    fun updateTrekkvedtakReberegningstidspkt(
        trekkvedtakId: TrekkvedtakId,
        session: Handle,
    ) {
        val antall =
            session
                .createUpdate(
                    """
                    UPDATE trekkvedtak
                    SET tidspkt_reberegn_kvalifisert = clock_timestamp()
                    WHERE id = :trekkvedtakId
                    """.trimIndent(),
                ).bind("trekkvedtakId", trekkvedtakId.id)
                .execute()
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

    private fun ResultSet.tilTrekkperiode(): Trekkperiode =
        Trekkperiode(
            id = TrekkperiodeId(getLong("id")),
            trekkvedtakId = getLong("trekkvedtak_id"),
            datoFom = getObject("dato_fom", LocalDate::class.java),
            datoTom = getObject("dato_tom", LocalDate::class.java),
            sats = getBigDecimal("sats"),
            satstype = SatsType.valueOf(getString("satstype")),
            bruker = getString("bruker"),
            tidspktReg = oppdragTidspunkt("tidspkt_reg"),
        )

    private fun ResultSet.tilOppslagTrekkperiode(trekkvedtakId: Long): Trekkperiode =
        Trekkperiode(
            id = TrekkperiodeId(getLong("oppslag_periode_id")),
            trekkvedtakId = trekkvedtakId,
            datoFom = getObject("oppslag_periode_dato_fom", LocalDate::class.java),
            datoTom = getObject("oppslag_periode_dato_tom", LocalDate::class.java),
            sats = getBigDecimal("oppslag_periode_sats"),
            satstype = SatsType.valueOf(getString("oppslag_periode_satstype")),
            bruker = getString("oppslag_periode_bruker"),
            tidspktReg = oppdragTidspunkt("oppslag_periode_tidspkt_reg"),
        )

    private fun ResultSet.tilOppslagTrekkFagomraade(
        trekkvedtakId: Long,
        fagomraadeId: Long,
    ): TrekkFagomraade =
        TrekkFagomraade(
            id = TrekkFagomraadeId(fagomraadeId),
            trekkvedtakId = trekkvedtakId,
            fagomraadeKode = getString("oppslag_fagomraade_kode"),
            tidspktReg = oppdragTidspunkt("oppslag_fagomraade_tidspkt_reg"),
        )

    private fun ResultSet.tilTrekkFagomraade(): TrekkFagomraade =
        TrekkFagomraade(
            id = TrekkFagomraadeId(getLong("id")),
            trekkvedtakId = getLong("trekkvedtak_id"),
            fagomraadeKode = getString("fagomraade_kode"),
            tidspktReg = oppdragTidspunkt("tidspkt_reg"),
        )

    private fun ResultSet.tilTrekkvedtak(): Trekkvedtak =
        Trekkvedtak(
            id = TrekkvedtakId(getLong("id")),
            eksternTrekkId = getLong("ekstern_trekk_id"),
            trekktypeKode = getString("trekktype"),
            kodeTrekkAlternativ = getString("trekkalternativ"),
            kreditorIdTss = getString("kreditor_tss_id"),
            kreditorTrekkId = getString("kreditor_trekk_id"),
            kreditorRef = getString("kreditor_ref"),
            belopSaldo = getBigDecimal("belop_saldo"),
            kreditorKid = getString("kreditor_kid"),
            gyldigTom = getObject("gyldig_tom", LocalDate::class.java),
            ansvarligEnhet = getString("ansv_enhet"),
            debitorId = getString("debitor_id"),
            datoPriFom = getObject("dato_pri_fom", LocalDate::class.java),
            kilde = getString("kilde"),
            trekkstatus = Trekkstatus.fromString(getString("trekkstatus")),
            bruker = getString("bruker"),
            tidspktReg = oppdragTidspunkt("tidspkt_reg"),
            mottatt = getObject("mottatt", OffsetDateTime::class.java).toInstant(),
            tidspktReberegnKvalifisert =
                getObject("tidspkt_reberegn_kvalifisert", OffsetDateTime::class.java).toInstant(),
        )
}
