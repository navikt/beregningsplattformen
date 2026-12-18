package apps.trekk.repository

import java.sql.ResultSet
import java.time.LocalDate
import java.time.OffsetDateTime

import apps.trekk.domain.SatsType
import apps.trekk.domain.TrekkFagomraade
import apps.trekk.domain.TrekkFagomraadeId
import apps.trekk.domain.Trekkperiode
import apps.trekk.domain.TrekkperiodeId
import apps.trekk.domain.Trekkstatus
import apps.trekk.domain.Trekkvedtak
import apps.trekk.domain.TrekkvedtakId
import apps.trekk.utils.oppdragTidspunkt
import apps.trekk.utils.oppdragTidssone
import org.jdbi.v3.core.Handle

class TrekkvedtakRepository {
    fun findGjeldendeForDebitor(
        debitorId: String,
        dato: LocalDate? = null,
        handle: Handle,
    ): List<Trekkvedtak> {
        val vedtak = hentGjeldendeVedtakForDebitor(debitorId, dato, handle)
        if (vedtak.isEmpty()) return emptyList()

        val vedtaksIder = vedtak.map { checkNotNull(it.id).id }
        val perioder = hentGjeldendeTrekkperioder(vedtaksIder, dato, handle).groupBy { it.trekkvedtakId }
        val fagomraader = hentTrekkFagomraader(vedtaksIder, handle).groupBy { it.trekkvedtakId }

        return vedtak.mapNotNull { trekkvedtak ->
            val id = checkNotNull(trekkvedtak.id).id
            val gjeldendePerioder = perioder[id].orEmpty()
            if (gjeldendePerioder.isEmpty()) {
                null
            } else {
                trekkvedtak.copy(
                    trekkperioder = gjeldendePerioder,
                    fagomraader = fagomraader[id].orEmpty(),
                )
            }
        }
    }

    private fun hentGjeldendeVedtakForDebitor(
        debitorId: String,
        dato: LocalDate? = null,
        handle: Handle,
    ): List<Trekkvedtak> {
        val gyldighetsfilter = if (dato == null) "" else "AND (gyldig_tom IS NULL OR gyldig_tom >= :dato)"
        val query =
            handle
                .createQuery(
                    """
                    SELECT id, ekstern_trekk_id, trekktype, trekkalternativ, kreditor_tss_id,
                           kreditor_trekk_id, kreditor_ref, belop_saldo, kreditor_kid,
                           gyldig_tom, ansv_enhet, debitor_id, dato_pri_fom, kilde,
                           trekkstatus, bruker, tidspkt_reg, mottatt, tidspkt_reberegn_kvalifisert
                    FROM trekkvedtak
                    WHERE debitor_id = :debitorId
                      AND trekkstatus = 'LOPE'
                      $gyldighetsfilter
                    ORDER BY id
                    """.trimIndent(),
                ).bind("debitorId", debitorId)
        if (dato != null) query.bind("dato", dato)
        return query
            .map { row, _ -> row.tilTrekkvedtak() }
            .list()
    }

    private fun hentGjeldendeTrekkperioder(
        vedtaksIder: List<Long>,
        dato: LocalDate? = null,
        handle: Handle,
    ): List<Trekkperiode> {
        val gyldighetsfilter = if (dato == null) "" else "AND dato_fom <= :dato AND (dato_tom IS NULL OR dato_tom >= :dato)"
        val query =
            handle
                .createQuery(
                    """
                    SELECT id, trekkvedtak_id, dato_fom, dato_tom, sats, satstype, bruker, tidspkt_reg
                    FROM trekkperiode
                    WHERE trekkvedtak_id IN (<vedtaksIder>)
                      $gyldighetsfilter
                    ORDER BY id
                    """.trimIndent(),
                ).bindList("vedtaksIder", vedtaksIder)
        if (dato != null) query.bind("dato", dato)
        return query
            .map { row, _ -> row.tilTrekkperiode() }
            .list()
    }

    private fun hentTrekkFagomraader(
        vedtaksIder: List<Long>,
        handle: Handle,
    ): List<TrekkFagomraade> =
        handle
            .createQuery(
                """
                SELECT id, trekkvedtak_id, fagomraade_kode, tidspkt_reg
                FROM trekk_i_fagomraade
                WHERE trekkvedtak_id IN (<vedtaksIder>)
                ORDER BY id
                """.trimIndent(),
            ).bindList("vedtaksIder", vedtaksIder)
            .map { row, _ -> row.tilTrekkFagomraade() }
            .list()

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
        handle: Handle,
    ): List<TrekkFagomraade> =
        handle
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
        handle: Handle,
    ): List<Trekkperiode> =
        handle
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
        handle: Handle,
    ): Long? {
        val params = trekkvedtak.parametre()
        val id =
            handle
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
        handle: Handle,
    ) {
        val params =
            endretTrekkvedtak.parametre() + ("trekkvedtakId" to trekkvedtakId.id)
        val antall =
            handle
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
        handle: Handle,
    ) {
        val antall =
            handle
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
