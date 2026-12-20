package apps.beregningsplattform.skattekortmottak.intern

import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.Year
import java.time.ZoneOffset

import libs.domene.identifikator.Personidentifikator
import libs.domene.skattekort.Forskuddstrekk
import libs.domene.skattekort.ForskuddstrekkId
import libs.domene.skattekort.ForskuddstrekkKode
import libs.domene.skattekort.ForskuddstrekkType
import libs.domene.skattekort.ResultatForSkattekort
import libs.domene.skattekort.Skattekort
import libs.domene.skattekort.SkattekortId
import libs.domene.skattekort.Tilleggsopplysning
import libs.kotlinx.KotlinxJson
import org.jdbi.v3.core.Handle

internal object SkattekortRepository {
    fun lagre(
        handle: Handle,
        skattekort: Skattekort,
        bruker: String,
    ): SkattekortId = checkNotNull(lagre(handle, skattekort, bruker, kildeId = null))

    fun lagreMottatt(
        tx: Handle,
        skattekort: Skattekort,
        kildeId: Long?,
    ) {
        lagre(tx, skattekort, bruker = "sokos-skattekort", kildeId)
    }

    private fun lagre(
        handle: Handle,
        skattekort: Skattekort,
        bruker: String,
        kildeId: Long?,
    ): SkattekortId? {
        require(skattekort.id == null) { "Skattekort kan ikke ha id ved lagring" }
        require(skattekort.forskuddsTrekk.all { it.id == null }) { "Forskuddstrekk kan ikke ha id ved lagring" }
        require(bruker.isNotBlank()) { "Bruker kan ikke være blank" }
        require(skattekort.inntektsaar in 1900..9999) { "Inntektsår må være mellom 1900 og 9999" }

        val skattekortId =
            handle
                .createUpdate(
                    """
                    INSERT INTO skattekortmottak.skattekort
                        (personident, inntektsaar, kilde, identifikator, utstedt_dato, tidspkt_reg, tilleggsopplysning,
                         sokos_skattekort_id, resultat_for_skattekort)
                    VALUES
                        (:personident, :inntektsaar, :kilde, :identifikator, :utstedtDato, :tidspktReg, :tilleggsopplysning,
                         :kildeId, :resultat)
                    ON CONFLICT (sokos_skattekort_id) DO NOTHING
                    """.trimIndent(),
                ).bind("personident", skattekort.personident)
                .bind("inntektsaar", skattekort.inntektsaar)
                .bind("kilde", skattekort.kilde)
                .bind("identifikator", skattekort.identifikator)
                .bind("utstedtDato", skattekort.utstedtDato)
                .bind("tidspktReg", skattekort.tidspktReg.tilUtc())
                .bindByType("kildeId", kildeId, Long::class.javaObjectType)
                .bind("resultat", skattekort.resultatForSkattekort?.value)
                .bind(
                    "tilleggsopplysning",
                    KotlinxJson.encodeToString(skattekort.tilleggsopplysning.map { it.value }),
                ).executeAndReturnGeneratedKeys("id")
                .mapTo(Long::class.java)
                .findOne()
                .orElse(null)
                ?.let(::SkattekortId) ?: return null

        skattekort.forskuddsTrekk.forEach { trekk ->
            handle
                .createUpdate(
                    """
                    INSERT INTO skattekortmottak.forskuddstrekk
                        (skattekort_id, type_forskuddstrekk, trekkode, trekktabell, prosentsats,
                         antall_mnd_for_trekk, frikort_belop, bruker, tidspkt_reg)
                    VALUES
                        (:skattekortId, :type, :trekkode, :trekktabell, :prosentsats,
                         :antallMndForTrekk, :frikortBelop, :bruker, :tidspktReg)
                    """.trimIndent(),
                ).bind("skattekortId", skattekortId.id)
                .bind("type", trekk.typeForskuddsTrekk.value)
                .bind("trekkode", trekk.trekkKode.value)
                .bind("trekktabell", trekk.trekktabell)
                .bind("prosentsats", trekk.prosentsats)
                .bind("antallMndForTrekk", trekk.antallMndForTrekk)
                .bind("frikortBelop", trekk.frikortBelop)
                .bind("bruker", bruker)
                .bind("tidspktReg", trekk.tidspktReg.tilUtc())
                .execute()
        }

        return skattekortId
    }

    fun les(
        handle: Handle,
        id: SkattekortId,
    ): Skattekort? =
        handle
            .createQuery(
                """
                SELECT *
                FROM skattekortmottak.skattekort
                WHERE id = :id
                """.trimIndent(),
            ).bind("id", id.id)
            .map { rs, _ -> rs.tilSkattekort() }
            .list()
            .singleOrNull()
            ?.let { handle.medForskuddstrekk(it) }

    fun les(
        handle: Handle,
        personident: String,
        inntektsaar: Int,
    ): List<Skattekort> {
        require(personident.length == 11 && personident.all { it in '0'..'9' }) {
            "Personident må bestå av 11 ASCII-siffer"
        }
        require(inntektsaar in 1900..9999) { "Inntektsår må være mellom 1900 og 9999" }

        return handle
            .createQuery(
                """
                SELECT *
                FROM skattekortmottak.skattekort
                WHERE personident = :personident AND inntektsaar = :inntektsaar
                ORDER BY id ASC
                """.trimIndent(),
            ).bind("personident", personident)
            .bind("inntektsaar", inntektsaar)
            .map { rs, _ -> rs.tilSkattekort() }
            .list()
            .map { handle.medForskuddstrekk(it) }
    }

    fun finnes(
        handle: Handle,
        fnr: Personidentifikator,
        year: Year,
    ): Boolean {
        validerPersonidentOgAar(fnr.identifikator, year.value)
        return handle
            .createQuery(
                """
                SELECT EXISTS (
                    SELECT 1 FROM skattekortmottak.forskuddstrekk trekk WHERE trekk.skattekort_id = kort.id
                )
                FROM skattekortmottak.skattekort kort
                WHERE kort.personident = :personident AND kort.inntektsaar = :inntektsaar
                ORDER BY kort.id DESC
                LIMIT 1
                """.trimIndent(),
            ).bind("personident", fnr.identifikator)
            .bind("inntektsaar", year.value)
            .mapTo(Boolean::class.java)
            .findOne()
            .orElse(false)
    }

    private fun Handle.medForskuddstrekk(forelder: Skattekort): Skattekort {
        val barn =
            createQuery(
                """
                SELECT *
                FROM skattekortmottak.forskuddstrekk
                WHERE skattekort_id = :skattekortId
                ORDER BY id ASC
                """.trimIndent(),
            ).bind("skattekortId", requireNotNull(forelder.id).id)
                .map { rs, _ -> rs.tilForskuddstrekk() }
                .list()
        return forelder.copy(forskuddsTrekk = barn)
    }

    private fun ResultSet.tilSkattekort(): Skattekort =
        Skattekort(
            id = SkattekortId(getLong("id")),
            personident = getString("personident"),
            inntektsaar = getInt("inntektsaar"),
            kilde = getString("kilde"),
            identifikator = getObject("identifikator", Int::class.javaObjectType),
            utstedtDato = getObject("utstedt_dato", LocalDate::class.java),
            tidspktReg = tilUtc("tidspkt_reg"),
            tilleggsopplysning = tilTilleggsopplysning(getString("tilleggsopplysning")),
            resultatForSkattekort = getString("resultat_for_skattekort")?.let(ResultatForSkattekort::fromValue),
        )

    private fun ResultSet.tilForskuddstrekk(): Forskuddstrekk =
        Forskuddstrekk(
            id = ForskuddstrekkId(getLong("id")),
            typeForskuddsTrekk = ForskuddstrekkType.fromValue(getString("type_forskuddstrekk")),
            trekkKode = ForskuddstrekkKode.fromValue(getString("trekkode")),
            trekktabell = getString("trekktabell"),
            prosentsats = getBigDecimal("prosentsats"),
            antallMndForTrekk = getBigDecimal("antall_mnd_for_trekk"),
            frikortBelop = getObject("frikort_belop", Int::class.javaObjectType),
            tidspktReg = tilUtc("tidspkt_reg"),
        )

    private fun tilTilleggsopplysning(json: String?): Set<Tilleggsopplysning> =
        if (json == null) {
            emptySet()
        } else {
            KotlinxJson
                .decodeFromString<List<String>>(json)
                .map(Tilleggsopplysning::fromValue)
                .toSet()
        }

    private fun ResultSet.tilUtc(kolonne: String): LocalDateTime = getObject(kolonne, OffsetDateTime::class.java).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()

    private fun LocalDateTime.tilUtc(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
