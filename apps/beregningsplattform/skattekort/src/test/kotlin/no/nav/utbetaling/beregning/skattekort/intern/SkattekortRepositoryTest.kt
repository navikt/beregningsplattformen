package no.nav.utbetaling.beregning.skattekort.intern

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.TimeZone

import com.zaxxer.hikari.HikariDataSource
import domene.skattekort.Forskuddstrekk
import domene.skattekort.ForskuddstrekkId
import domene.skattekort.ForskuddstrekkKode
import domene.skattekort.ForskuddstrekkType
import domene.skattekort.Skattekort
import domene.skattekort.SkattekortId
import domene.skattekort.Tilleggsopplysning
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.flywaydb.core.Flyway
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.statement.UnableToExecuteStatementException
import org.testcontainers.containers.PostgreSQLContainer

private fun skattekort(
    id: SkattekortId? = null,
    inntektsaar: Int = 2026,
    forskuddsTrekk: List<Forskuddstrekk> = barn(),
) = Skattekort(
    id = id,
    personident = "01020304050",
    inntektsaar = inntektsaar,
    kilde = "skatteetaten",
    identifikator = 123456,
    utstedtDato = LocalDate.of(2025, 12, 1),
    tidspktReg = LocalDateTime.of(2026, 1, 2, 3, 4, 5, 123_456_000),
    tilleggsopplysning =
        linkedSetOf(
            Tilleggsopplysning.KILDESKATT_PAA_LOENN,
            Tilleggsopplysning.OPPHOLD_PAA_SVALBARD,
            Tilleggsopplysning.KILDESKATT_PENSJONIST,
            Tilleggsopplysning.OPPHOLD_I_TILTAKSSONE,
        ),
    forskuddsTrekk = forskuddsTrekk,
)

private fun barn(id: ForskuddstrekkId? = null) =
    listOf(
        Forskuddstrekk(
            id = id,
            typeForskuddsTrekk = ForskuddstrekkType.TABELLKORT,
            trekkKode = ForskuddstrekkKode.PENSJON,
            trekktabell = "7100",
            prosentsats = null,
            antallMndForTrekk = BigDecimal("10.5"),
            frikortBelop = null,
            tidspktReg = LocalDateTime.of(2026, 2, 3, 4, 5, 6, 234_567_000),
        ),
        Forskuddstrekk(
            typeForskuddsTrekk = ForskuddstrekkType.PROSENTKORT,
            trekkKode = ForskuddstrekkKode.LOENN_FRA_NAV,
            trekktabell = null,
            prosentsats = BigDecimal("33.50"),
            antallMndForTrekk = null,
            frikortBelop = null,
            tidspktReg = LocalDateTime.of(2026, 3, 4, 5, 6, 7, 345_678_000),
        ),
        Forskuddstrekk(
            typeForskuddsTrekk = ForskuddstrekkType.FRIKORT,
            trekkKode = ForskuddstrekkKode.LOENN_FRA_HOVEDARBEIDSGIVER,
            trekktabell = null,
            prosentsats = null,
            antallMndForTrekk = null,
            frikortBelop = 55000,
            tidspktReg = LocalDateTime.of(2026, 4, 5, 6, 7, 8, 456_789_000),
        ),
    )

private data class ForelderRad(
    val personident: String,
    val inntektsaar: Int,
    val kilde: String,
    val identifikator: Int?,
    val utstedtDato: LocalDate?,
    val tidspktReg: OffsetDateTime,
    val tilleggsopplysning: String?,
)

private data class BarnRad(
    val skattekortId: Long,
    val type: String,
    val trekkode: String,
    val trekktabell: String?,
    val prosentsats: BigDecimal?,
    val antallMnd: BigDecimal?,
    val frikortBelop: Int?,
    val bruker: String,
    val tidspktReg: OffsetDateTime,
)

class SkattekortRepositoryTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        var dataSource: HikariDataSource? = null
        lateinit var jdbi: Jdbi

        beforeSpec {
            postgres.start()
            val database =
                HikariDataSource().apply {
                    jdbcUrl = postgres.jdbcUrl
                    username = postgres.username
                    password = postgres.password
                }
            dataSource = database
            Flyway
                .configure()
                .dataSource(database)
                .schemas("skattekort")
                .locations("classpath:db/migration/skattekort")
                .load()
                .migrate()
            jdbi = Jdbi.create(database)
        }

        afterSpec {
            try {
                dataSource?.close()
            } finally {
                postgres.stop()
            }
        }

        beforeEach {
            jdbi.useHandle<Exception> { handle ->
                handle.execute("TRUNCATE TABLE skattekort.forskuddstrekk, skattekort.skattekort")
            }
        }

        test("oppretter et tomt skjema med gjeldende migrering") {
            jdbi.useHandle<Exception> { handle ->
                listOf("skattekort.skattekort", "skattekort.forskuddstrekk").forEach { tabell ->
                    handle
                        .createQuery("SELECT count(*) FROM $tabell")
                        .mapTo(Long::class.java)
                        .one() shouldBe 0L
                }
            }
        }

        fun antall(tabell: String): Long =
            jdbi.withHandle<Long, Exception> { handle ->
                handle.createQuery("SELECT count(*) FROM $tabell").mapTo(Long::class.java).one()
            }

        fun lagre(
            skattekort: Skattekort,
            bruker: String = "z123456",
        ): SkattekortId = jdbi.inTransaction<SkattekortId, Exception> { SkattekortRepository.lagre(it, skattekort, bruker) }

        fun utc(tid: LocalDateTime): java.time.Instant = tid.atOffset(ZoneOffset.UTC).toInstant()

        test("lagrer alle felter på skattekort og forskuddstrekk i rekkefølge") {
            val input = skattekort()
            val id = lagre(input, " z123456 ")

            val forelder =
                jdbi.withHandle<ForelderRad, Exception> { handle ->
                    handle
                        .createQuery("SELECT * FROM skattekort.skattekort WHERE id = :id")
                        .bind("id", id.id)
                        .map { rs, _ ->
                            ForelderRad(
                                rs.getString("personident"),
                                rs.getInt("inntektsaar"),
                                rs.getString("kilde"),
                                rs.getObject("identifikator", Int::class.javaObjectType),
                                rs.getObject("utstedt_dato", LocalDate::class.java),
                                rs.getObject("tidspkt_reg", OffsetDateTime::class.java),
                                rs.getString("tilleggsopplysning"),
                            )
                        }.one()
                }
            forelder.personident shouldBe "01020304050"
            forelder.inntektsaar shouldBe 2026
            forelder.kilde shouldBe "skatteetaten"
            forelder.identifikator shouldBe 123456
            forelder.utstedtDato shouldBe LocalDate.of(2025, 12, 1)
            forelder.tidspktReg.toInstant() shouldBe utc(input.tidspktReg)
            forelder.tilleggsopplysning shouldBe
                """["kildeskattPaaLoenn","oppholdPaaSvalbard","kildeskattpensjonist","oppholdITiltakssone"]"""

            val barn =
                jdbi.withHandle<List<BarnRad>, Exception> { handle ->
                    handle
                        .createQuery("SELECT * FROM skattekort.forskuddstrekk ORDER BY id")
                        .map { rs, _ ->
                            BarnRad(
                                rs.getLong("skattekort_id"),
                                rs.getString("type_forskuddstrekk"),
                                rs.getString("trekkode"),
                                rs.getString("trekktabell"),
                                rs.getBigDecimal("prosentsats"),
                                rs.getBigDecimal("antall_mnd_for_trekk"),
                                rs.getObject("frikort_belop", Int::class.javaObjectType),
                                rs.getString("bruker"),
                                rs.getObject("tidspkt_reg", OffsetDateTime::class.java),
                            )
                        }.list()
                }
            antall("skattekort.skattekort") shouldBe 1L
            barn.size shouldBe 3
            barn.map { it.skattekortId }.toSet() shouldBe setOf(id.id)
            barn.map { it.type } shouldBe listOf("tabell", "prosent", "frikort")
            barn.map { it.trekkode } shouldBe listOf("pensjon", "loennFraNAV", "loennFraHovedarbeidsgiver")
            barn.map { it.trekktabell } shouldBe listOf("7100", null, null)
            barn.map { it.prosentsats?.toPlainString() } shouldBe listOf(null, "33.50", null)
            barn.map { it.antallMnd?.toPlainString() } shouldBe listOf("10.5", null, null)
            barn.map { it.frikortBelop } shouldBe listOf(null, null, 55000)
            barn.map { it.bruker }.toSet() shouldBe setOf(" z123456 ")
            barn.map { it.tidspktReg.toInstant() } shouldBe input.forskuddsTrekk.map { utc(it.tidspktReg) }
        }

        test("lagrer tom tilleggsopplysning som tom JSON-liste og skattekort uten barn") {
            val id =
                lagre(
                    skattekort().copy(
                        tilleggsopplysning = emptySet(),
                        identifikator = null,
                        utstedtDato = null,
                        forskuddsTrekk = emptyList(),
                    ),
                )

            jdbi.withHandle<Unit, Exception> { handle ->
                handle
                    .createQuery("SELECT tilleggsopplysning FROM skattekort.skattekort WHERE id = :id")
                    .bind("id", id.id)
                    .mapTo(String::class.java)
                    .one() shouldBe "[]"
                handle
                    .createQuery("SELECT identifikator IS NULL AND utstedt_dato IS NULL FROM skattekort.skattekort")
                    .mapTo(Boolean::class.java)
                    .one() shouldBe true
            }
            antall("skattekort.forskuddstrekk") shouldBe 0L
        }

        test("endrer ikke input-objektet og tildeler ny id for hvert kall") {
            val input = skattekort()
            val kopi = input.copy()
            val første = lagre(input)
            val andre = lagre(input)

            (første.id == andre.id) shouldBe false
            input shouldBe kopi
            input.id shouldBe null
            input.forskuddsTrekk.map { it.id } shouldBe listOf(null, null, null)
            antall("skattekort.skattekort") shouldBe 2L
            antall("skattekort.forskuddstrekk") shouldBe 6L
        }

        test("avviser skattekort med id før noe skrives") {
            shouldThrow<IllegalArgumentException> { lagre(skattekort(id = SkattekortId(1))) }
            antall("skattekort.skattekort") shouldBe 0L
            antall("skattekort.forskuddstrekk") shouldBe 0L
        }

        test("avviser forskuddstrekk med id før noe skrives") {
            val medId = barn().let { listOf(it[0], it[1].copy(id = ForskuddstrekkId(7)), it[2]) }
            shouldThrow<IllegalArgumentException> { lagre(skattekort(forskuddsTrekk = medId)) }
            antall("skattekort.skattekort") shouldBe 0L
            antall("skattekort.forskuddstrekk") shouldBe 0L
        }

        listOf(1899, 10000).forEach { aar ->
            test("avviser inntektsår $aar før noe skrives") {
                shouldThrow<IllegalArgumentException> { lagre(skattekort(inntektsaar = aar)) }
                antall("skattekort.skattekort") shouldBe 0L
                antall("skattekort.forskuddstrekk") shouldBe 0L
            }
        }

        listOf(1900, 9999).forEach { aar ->
            test("godtar inntektsår $aar på grensen") {
                lagre(skattekort(inntektsaar = aar))
                antall("skattekort.skattekort") shouldBe 1L
            }
        }

        listOf("", "   ").forEach { bruker ->
            test("avviser blank bruker '$bruker' før noe skrives") {
                shouldThrow<IllegalArgumentException> { lagre(skattekort(), bruker) }
                shouldThrow<IllegalArgumentException> { lagre(skattekort(forskuddsTrekk = emptyList()), bruker) }
                antall("skattekort.skattekort") shouldBe 0L
                antall("skattekort.forskuddstrekk") shouldBe 0L
            }
        }
        fun utenIder(skattekort: Skattekort): Skattekort =
            skattekort.copy(id = null, forskuddsTrekk = skattekort.forskuddsTrekk.map { it.copy(id = null) })

        fun les(id: SkattekortId): Skattekort? = jdbi.inTransaction<Skattekort?, Exception> { SkattekortRepository.les(it, id) }

        fun les(
            personident: String,
            inntektsaar: Int,
        ): List<Skattekort> = jdbi.inTransaction<List<Skattekort>, Exception> { SkattekortRepository.les(it, personident, inntektsaar) }

        test("leser komplett aggregat med id-er og alle felter") {
            val input = skattekort()
            val id = lagre(input)

            val lest = les(id)!!

            lest.id shouldBe id
            utenIder(lest) shouldBe input
            lest.forskuddsTrekk.forEach { it.id shouldNotBe null }
            lest.forskuddsTrekk.map { it.id }.toSet() shouldHaveSize 3
            lest.forskuddsTrekk.map { it.id!!.id }.zipWithNext().forEach { (a, b) -> (a < b) shouldBe true }
            lest.forskuddsTrekk.map { it.trekkKode } shouldBe input.forskuddsTrekk.map { it.trekkKode }
        }

        test("leser skattekort med manglende id som null") {
            lagre(skattekort())
            les(SkattekortId(-1)) shouldBe null
        }

        test("returnerer tom liste når person eller år mangler") {
            les("01020304050", 2026).shouldBeEmpty()
            lagre(skattekort())
            les("11111111111", 2026).shouldBeEmpty()
            les("01020304050", 2027).shouldBeEmpty()
        }

        test("leser nullbare felter, tomt sett og skattekort uten barn") {
            val input =
                skattekort().copy(
                    identifikator = null,
                    utstedtDato = null,
                    tilleggsopplysning = emptySet(),
                    forskuddsTrekk = emptyList(),
                )
            val id = lagre(input)

            les(id) shouldBe input.copy(id = id)
        }

        test("leser identiske lagringer som separate versjoner med uavhengige barn-id-er") {
            val input = skattekort()
            val første = lagre(input)
            val andre = lagre(input)

            val lest = les("01020304050", 2026)

            lest.map { it.id } shouldBe listOf(første, andre)
            lest.forEach { utenIder(it) shouldBe input }
            val barnIder = lest.flatMap { it.forskuddsTrekk.map { trekk -> trekk.id } }
            barnIder.toSet() shouldHaveSize 6
        }

        test("utelater andre personer og år uten å blande barn") {
            val ønsket = skattekort(forskuddsTrekk = barn().take(1))
            val id = lagre(ønsket)
            lagre(skattekort(inntektsaar = 2027))
            lagre(skattekort().copy(personident = "11111111111", forskuddsTrekk = barn().drop(1)))

            val lest = les("01020304050", 2026)

            lest.map { it.id } shouldBe listOf(id)
            lest.single().forskuddsTrekk.map { it.trekkKode } shouldBe listOf(ForskuddstrekkKode.PENSJON)
        }

        listOf("", "0102030405", "0102030405a", "٠١٠٢٠٣٠٤٠٥٠", "1' OR '1'='1").forEach { ident ->
            test("avviser ugyldig personident '$ident' ved oppslag") {
                shouldThrow<IllegalArgumentException> { les(ident, 2026) }
            }
        }

        listOf(1899, 10000).forEach { aar ->
            test("avviser ugyldig inntektsår $aar ved oppslag") {
                shouldThrow<IllegalArgumentException> { les("01020304050", aar) }
            }
        }

        fun oppdater(
            sql: String,
            vararg verdier: Any,
        ) = jdbi.useHandle<Exception> { handle ->
            handle.createUpdate(sql).also { u -> verdier.forEachIndexed { i, v -> u.bind(i, v) } }.execute()
        }

        test("avviser argumentfeil uten skriving selv når transaksjonen fortsetter på samme handle") {
            val ugyldige =
                listOf(
                    skattekort(id = SkattekortId(1)) to "z123456",
                    skattekort(forskuddsTrekk = barn().let { listOf(it[0], it[1].copy(id = ForskuddstrekkId(7))) }) to "z123456",
                    skattekort() to "  ",
                    skattekort(inntektsaar = 1899) to "z123456",
                    skattekort(inntektsaar = 10000) to "z123456",
                )
            jdbi.useTransaction<Exception> { handle ->
                ugyldige.forEach { (kort, bruker) ->
                    shouldThrow<IllegalArgumentException> { SkattekortRepository.lagre(handle, kort, bruker) }
                    handle.createQuery("SELECT count(*) FROM skattekort.skattekort").mapTo(Long::class.java).one() shouldBe 0L
                    handle.createQuery("SELECT count(*) FROM skattekort.forskuddstrekk").mapTo(Long::class.java).one() shouldBe 0L
                }
            }
        }

        test("lagrer og leser alle kombinasjoner av type og trekkode med grenseverdier") {
            val kombinasjoner = ForskuddstrekkType.entries.flatMap { t -> ForskuddstrekkKode.entries.map { k -> t to k } }
            val trekk =
                kombinasjoner.mapIndexed { i, (type, kode) ->
                    Forskuddstrekk(
                        typeForskuddsTrekk = type,
                        trekkKode = kode,
                        trekktabell = if (type == ForskuddstrekkType.TABELLKORT) "7100" else null,
                        prosentsats = if (type == ForskuddstrekkType.PROSENTKORT) BigDecimal("0.00") else null,
                        antallMndForTrekk = if (type == ForskuddstrekkType.TABELLKORT) BigDecimal("0.0") else null,
                        frikortBelop = if (type == ForskuddstrekkType.FRIKORT && i % 2 == 0) 0 else null,
                        tidspktReg = LocalDateTime.of(2026, 5, 6, 7, 8, 9, (i + 1) * 1_000),
                    )
                }
            val input = skattekort(forskuddsTrekk = trekk)
            val id = lagre(input)

            val lagret =
                jdbi.withHandle<List<Pair<String, String>>, Exception> { handle ->
                    handle
                        .createQuery("SELECT type_forskuddstrekk, trekkode FROM skattekort.forskuddstrekk ORDER BY id")
                        .map { rs, _ -> rs.getString(1) to rs.getString(2) }
                        .list()
                }
            lagret shouldBe kombinasjoner.map { (t, k) -> t.value to k.value }
            utenIder(les(id)!!) shouldBe input
            les("01020304050", 2026).single().let { utenIder(it) shouldBe input }
        }

        test("leser desimaler med lagret skala som numerisk like") {
            val input =
                skattekort(
                    forskuddsTrekk =
                        listOf(
                            barn()[0].copy(trekktabell = "7100", antallMndForTrekk = BigDecimal("10")),
                            barn()[1].copy(prosentsats = BigDecimal("33.5")),
                        ),
                )
            val lest = les(lagre(input))!!.forskuddsTrekk

            lest[0].antallMndForTrekk!!.compareTo(BigDecimal("10")) shouldBe 0
            lest[1].prosentsats!!.compareTo(BigDecimal("33.5")) shouldBe 0
            lest[0].antallMndForTrekk!!.toPlainString() shouldBe "10.0"
            lest[1].prosentsats!!.toPlainString() shouldBe "33.50"
        }

        test("leser NULL tilleggsopplysning som tomt sett med begge lesemetoder") {
            val id = lagre(skattekort())
            oppdater("UPDATE skattekort.skattekort SET tilleggsopplysning = NULL")

            les(id)!!.tilleggsopplysning.shouldBeEmpty()
            les("01020304050", 2026).single().tilleggsopplysning.shouldBeEmpty()
        }

        listOf("{", "null", """["ukjent"]""", """{"a":1}""").forEach { json ->
            test("feiler ved ugyldig lagret tilleggsopplysning '$json' med begge lesemetoder") {
                val id = lagre(skattekort())
                oppdater("UPDATE skattekort.skattekort SET tilleggsopplysning = ?", json)

                val erIllegalArgumentEllerState = { e: Throwable -> e is IllegalArgumentException || e is IllegalStateException }
                erIllegalArgumentEllerState(shouldThrow<RuntimeException> { les(id) }) shouldBe true
                erIllegalArgumentEllerState(shouldThrow<RuntimeException> { les("01020304050", 2026) }) shouldBe true
            }
        }

        listOf("type_forskuddstrekk", "trekkode").forEach { kolonne ->
            test("feiler ved ukjent lagret $kolonne med begge lesemetoder") {
                val id = lagre(skattekort())
                oppdater("UPDATE skattekort.forskuddstrekk SET $kolonne = 'ukjent' WHERE id = (SELECT min(id) FROM skattekort.forskuddstrekk)")

                shouldThrow<IllegalStateException> { les(id) }
                shouldThrow<IllegalStateException> { les("01020304050", 2026) }
            }
        }

        test("duplikat av type og trekkode ruller tilbake hele transaksjonen til kalleren") {
            val duplikat = barn().let { listOf(it[0], it[0]) }
            shouldThrow<UnableToExecuteStatementException> {
                jdbi.useTransaction<Exception> { handle -> SkattekortRepository.lagre(handle, skattekort(forskuddsTrekk = duplikat), "z123456") }
            }
            antall("skattekort.skattekort") shouldBe 0L
            antall("skattekort.forskuddstrekk") shouldBe 0L
        }

        test("kallerens unntak etter vellykket lagring ruller tilbake alle rader") {
            shouldThrow<IllegalStateException> {
                jdbi.useTransaction<Exception> { handle ->
                    SkattekortRepository.lagre(handle, skattekort(), "z123456")
                    throw IllegalStateException("kaller feilet")
                }
            }
            antall("skattekort.skattekort") shouldBe 0L
            antall("skattekort.forskuddstrekk") shouldBe 0L
        }

        test("bevarer tidspunkt uavhengig av JVM- og databasesesjonens tidssone") {
            val original = TimeZone.getDefault()
            try {
                TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Honolulu"))
                val input = skattekort()
                val id =
                    jdbi.inTransaction<SkattekortId, Exception> { handle ->
                        handle.execute("SET LOCAL TIME ZONE 'Europe/Oslo'")
                        SkattekortRepository.lagre(handle, input, "z123456")
                    }
                val lest =
                    jdbi.inTransaction<Skattekort?, Exception> { handle ->
                        handle.execute("SET LOCAL TIME ZONE 'Asia/Tokyo'")
                        SkattekortRepository.les(handle, id)
                    }!!

                utenIder(lest) shouldBe input
                val rå =
                    jdbi.withHandle<List<java.time.Instant>, Exception> { handle ->
                        val forelder =
                            handle
                                .createQuery("SELECT tidspkt_reg FROM skattekort.skattekort WHERE id = :id")
                                .bind("id", id.id)
                                .map { rs, _ -> rs.getObject(1, OffsetDateTime::class.java).toInstant() }
                                .one()
                        val barn =
                            handle
                                .createQuery("SELECT tidspkt_reg FROM skattekort.forskuddstrekk WHERE skattekort_id = :id ORDER BY id")
                                .bind("id", id.id)
                                .map { rs, _ -> rs.getObject(1, OffsetDateTime::class.java).toInstant() }
                                .list()
                        listOf(forelder) + barn
                    }
                rå shouldBe (listOf(input.tidspktReg) + input.forskuddsTrekk.map { it.tidspktReg }).map { utc(it) }
            } finally {
                TimeZone.setDefault(original)
            }
        }
    })
