package no.nav.utbetaling.beregning.skattekort.intern

import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

import domene.skattekort.Forskuddstrekk
import domene.skattekort.ForskuddstrekkId
import domene.skattekort.ForskuddstrekkKode
import domene.skattekort.ForskuddstrekkType
import domene.skattekort.Skattekort
import domene.skattekort.SkattekortId
import domene.skattekort.Tilleggsopplysning
import libs.kotlinx.KotlinxJson
import org.intellij.lang.annotations.Language
import org.jdbi.v3.core.Handle

internal object SkattekortRepository {
    @Language("PostgreSQL")
    private val skattekortSql =
        """
        INSERT INTO skattekort.skattekort
            (personident, inntektsaar, kilde, identifikator, utstedt_dato, tidspkt_reg, tilleggsopplysning)
        VALUES
            (:personident, :inntektsaar, :kilde, :identifikator, :utstedtDato, :tidspktReg, :tilleggsopplysning)
        """.trimIndent()

    @Language("PostgreSQL")
    private val forskuddstrekkSql =
        """
        INSERT INTO skattekort.forskuddstrekk
            (skattekort_id, type_forskuddstrekk, trekkode, trekktabell, prosentsats,
             antall_mnd_for_trekk, frikort_belop, bruker, tidspkt_reg)
        VALUES
            (:skattekortId, :type, :trekkode, :trekktabell, :prosentsats,
             :antallMndForTrekk, :frikortBelop, :bruker, :tidspktReg)
        """.trimIndent()

    @Language("PostgreSQL")
    private val lesSkattekortSql = """SELECT * 
        FROM skattekort.skattekort 
        WHERE id = :id""".trimIndent()

    @Language("PostgreSQL")
    private val lesSkattekortForPersonOgAarSql = """SELECT * 
        FROM skattekort.skattekort 
        WHERE personident = :personident AND inntektsaar = :inntektsaar 
        ORDER BY id ASC""".trimIndent()

    @Language("PostgreSQL")
    private val lesForskuddstrekkSql =
        """
        SELECT *
        FROM skattekort.forskuddstrekk
        WHERE skattekort_id = :skattekortId
        ORDER BY id ASC
        """.trimIndent()

    fun lagre(
        handle: Handle,
        skattekort: Skattekort,
        bruker: String,
    ): SkattekortId {
        require(skattekort.id == null) { "Skattekort kan ikke ha id ved lagring" }
        require(skattekort.forskuddsTrekk.all { it.id == null }) { "Forskuddstrekk kan ikke ha id ved lagring" }
        require(bruker.isNotBlank()) { "Bruker kan ikke være blank" }
        require(skattekort.inntektsaar in 1900..9999) { "Inntektsår må være mellom 1900 og 9999" }

        val skattekortId =
            handle
                .createUpdate(skattekortSql)
                .bind("personident", skattekort.personident)
                .bind("inntektsaar", skattekort.inntektsaar)
                .bind("kilde", skattekort.kilde)
                .bind("identifikator", skattekort.identifikator)
                .bind("utstedtDato", skattekort.utstedtDato)
                .bind("tidspktReg", skattekort.tidspktReg.tilUtc())
                .bind(
                    "tilleggsopplysning",
                    KotlinxJson.encodeToString(skattekort.tilleggsopplysning.map { it.value }),
                ).executeAndReturnGeneratedKeys("id")
                .mapTo(Long::class.java)
                .one()
                .let(::SkattekortId)

        skattekort.forskuddsTrekk.forEach { trekk ->
            handle
                .createUpdate(forskuddstrekkSql)
                .bind("skattekortId", skattekortId.id)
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
    ): Skattekort? {
        return handle
            .createQuery(lesSkattekortSql)
            .bind("id", id.id)
            .map { rs, _ -> rs.tilSkattekort() }
            .list()
            .singleOrNull()
            ?.let { handle.medForskuddstrekk(it) }
    }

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
            .createQuery(lesSkattekortForPersonOgAarSql)
            .bind("personident", personident)
            .bind("inntektsaar", inntektsaar)
            .map { rs, _ -> rs.tilSkattekort() }
            .list()
            .map { handle.medForskuddstrekk(it) }
    }

    private fun Handle.medForskuddstrekk(forelder: Skattekort): Skattekort {
        val barn =
            createQuery(lesForskuddstrekkSql)
                .bind("skattekortId", requireNotNull(forelder.id).id)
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

    private fun ResultSet.tilUtc(kolonne: String): LocalDateTime =
        getObject(kolonne, OffsetDateTime::class.java).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()

    private fun LocalDateTime.tilUtc(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
