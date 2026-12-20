package apps.beregningsplattform.skattekortmottak.intern

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.Year
import java.time.ZoneOffset
import java.util.TimeZone

import apps.beregningsplattform.skattekortmottak.TestUtil.SYNTETISK_PERSONIDENT
import apps.beregningsplattform.skattekortmottak.TestUtil.readFromResource
import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.mockk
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
import org.flywaydb.core.Flyway
import org.jdbi.v3.core.Jdbi
import org.jdbi.v3.core.statement.UnableToCreateStatementException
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
                .schemas("skattekortmottak")
                .locations("classpath:db/migration/skattekortmottak")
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
                handle.execute("TRUNCATE TABLE skattekortmottak.forskuddstrekk, skattekortmottak.skattekort")
            }
        }

        test("mottak lagrer kort og trekk, hopper over ny levering av samme kort og bevarer nye kort") {
            val service = SkattekortService({ arbeid -> jdbi.useTransaction<Exception> { arbeid(it) } }, mockk())
            val melding = KotlinxJson.decodeFromString<SkattekortBestillingResponse>("motta-skattekort-bestilling.json".readFromResource())

            fun kort() = jdbi.withHandle<List<Skattekort>, Exception> { SkattekortRepository.les(it, SYNTETISK_PERSONIDENT, 2026) }

            service.behandleSkattekortBestilling(melding)
            service.behandleSkattekortBestilling(melding)

            kort().single().apply {
                identifikator shouldBe 42
                forskuddsTrekk.single().trekktabell shouldBe "7100"
                forskuddsTrekk.single().prosentsats shouldBe BigDecimal("25.75")
                tilleggsopplysning shouldBe setOf(Tilleggsopplysning.OPPHOLD_PAA_SVALBARD)
            }

            service.behandleSkattekortBestilling(melding.copy(id = requireNotNull(melding.id) + 1, identifikator = null))
            kort().map { it.identifikator } shouldBe listOf(42, null)
        }

        test("mottak uten forskuddstrekk og status lagres, men teller ikke som et skattekort") {
            val service = SkattekortService({ arbeid -> jdbi.useTransaction<Exception> { arbeid(it) } }, mockk())
            val melding = KotlinxJson.decodeFromString<SkattekortBestillingResponse>("motta-skattekort-bestilling.json".readFromResource())

            service.behandleSkattekortBestilling(melding.copy(forskuddstrekkList = emptyList(), resultatForSkattekort = null))

            jdbi.useHandle<Exception> { handle ->
                val svar = SkattekortRepository.les(handle, SYNTETISK_PERSONIDENT, 2026).single()
                svar.resultatForSkattekort shouldBe null
                svar.forskuddsTrekk.shouldBeEmpty()
                SkattekortRepository.finnes(handle, Personidentifikator(SYNTETISK_PERSONIDENT), Year.of(2026)) shouldBe false
            }
        }

        test("mottak avviser ukjent resultatkode uten å lagre svaret") {
            val service = SkattekortService({ arbeid -> jdbi.useTransaction<Exception> { arbeid(it) } }, mockk())
            val melding = KotlinxJson.decodeFromString<SkattekortBestillingResponse>("motta-skattekort-bestilling.json".readFromResource())

            shouldThrow<IllegalArgumentException> {
                service.behandleSkattekortBestilling(melding.copy(resultatForSkattekort = "NY_STATUS_FRA_AVSENDER"))
            }
            jdbi.useHandle<Exception> { handle ->
                SkattekortRepository.les(handle, SYNTETISK_PERSONIDENT, 2026).shouldBeEmpty()
            }
        }

        test("mottak lagrer status uten kortnummer eller forskuddstrekk") {
            val service = SkattekortService({ arbeid -> jdbi.useTransaction<Exception> { arbeid(it) } }, mockk())
            val melding =
                KotlinxJson.decodeFromString<SkattekortBestillingResponse>(
                    """
                    {
                      "fnr": "$SYNTETISK_PERSONIDENT",
                      "inntektsaar": 2026,
                      "kilde": "skatteetaten",
                      "resultatForSkattekort": "ikkeSkattekort",
                      "tilleggsopplysningList": ["oppholdPaaSvalbard"]
                    }
                    """.trimIndent(),
                )

            service.behandleSkattekortBestilling(melding)

            jdbi.useHandle<Exception> { handle ->
                val rad = handle.createQuery("SELECT * FROM skattekortmottak.skattekort").mapToMap().one()
                rad["resultat_for_skattekort"] shouldBe "ikkeSkattekort"
                rad["tilleggsopplysning"] shouldBe """["oppholdPaaSvalbard"]"""
                rad["sokos_skattekort_id"] shouldBe null
                rad["identifikator"] shouldBe null
                rad["utstedt_dato"] shouldBe null
                SkattekortRepository.finnes(handle, Personidentifikator(SYNTETISK_PERSONIDENT), Year.of(2026)) shouldBe false
                SkattekortRepository
                    .les(handle, SYNTETISK_PERSONIDENT, 2026)
                    .single()
                    .forskuddsTrekk
                    .shouldBeEmpty()
            }
        }

        test("siste svar avgjør om det finnes et skattekort") {
            val service = SkattekortService({ arbeid -> jdbi.useTransaction<Exception> { arbeid(it) } }, mockk())
            val melding = KotlinxJson.decodeFromString<SkattekortBestillingResponse>("motta-skattekort-bestilling.json".readFromResource())
            val utenKort =
                melding.copy(id = requireNotNull(melding.id) + 1, resultatForSkattekort = "ikkeSkattekort", forskuddstrekkList = emptyList())

            val medKort = melding.copy(resultatForSkattekort = "skattekortopplysningerOK")
            service.behandleSkattekortBestilling(medKort)
            service.behandleSkattekortBestilling(utenKort)
            service.behandleSkattekortBestilling(utenKort)
            service.behandleSkattekortBestilling(medKort)

            jdbi.useHandle<Exception> { handle ->
                handle
                    .createQuery("SELECT resultat_for_skattekort FROM skattekortmottak.skattekort ORDER BY id")
                    .mapTo(String::class.java)
                    .list() shouldBe listOf("skattekortopplysningerOK", "ikkeSkattekort")
                SkattekortRepository.finnes(handle, Personidentifikator(SYNTETISK_PERSONIDENT), Year.of(2026)) shouldBe false
                val historikk = SkattekortRepository.les(handle, SYNTETISK_PERSONIDENT, 2026)
                historikk shouldHaveSize 2
                historikk.first().identifikator shouldBe 42
                val siste = historikk.last()
                siste.resultatForSkattekort shouldBe ResultatForSkattekort.IKKE_SKATTEKORT
                siste.forskuddsTrekk.shouldBeEmpty()
                SkattekortRepository.les(handle, requireNotNull(siste.id)) shouldBe siste
            }

            service.behandleSkattekortBestilling(medKort.copy(id = requireNotNull(utenKort.id) + 1))

            jdbi.useHandle<Exception> { handle ->
                SkattekortRepository.finnes(handle, Personidentifikator(SYNTETISK_PERSONIDENT), Year.of(2026)) shouldBe true
                SkattekortRepository.les(handle, SYNTETISK_PERSONIDENT, 2026).last().forskuddsTrekk shouldHaveSize 1
            }
        }

        test("finnes matcher eksakt person og år i samme transaksjon også uten forskuddstrekk") {
            val fnr = Personidentifikator("00000000001")
            val year = Year.of(2026)
            jdbi.inTransaction<Unit, Exception> { handle ->
                SkattekortRepository.finnes(handle, fnr, year) shouldBe false
                repeat(2) {
                    SkattekortRepository.lagre(
                        handle,
                        skattekort(inntektsaar = year.value).copy(personident = fnr.identifikator),
                        "test",
                    )
                }
                SkattekortRepository.finnes(handle, fnr, year) shouldBe true
                SkattekortRepository.finnes(handle, fnr, Year.of(2025)) shouldBe false
                SkattekortRepository.finnes(handle, Personidentifikator("00000000000"), year) shouldBe false
            }
        }

        listOf(
            Triple("for kort personident", "123", 2026),
            Triple("personident med ikke-ASCII-sifre", "\uFF10".repeat(11), 2026),
            Triple("år før 1900", "00000000000", 1899),
            Triple("år etter 9999", "00000000000", 10000),
        ).forEach { (tilfelle, personident, år) ->
            test("finnes avviser $tilfelle") {
                jdbi.useHandle<Exception> { handle ->
                    shouldThrow<IllegalArgumentException> {
                        SkattekortRepository.finnes(handle, Personidentifikator(personident), Year.of(år))
                    }
                }
            }
        }

        test("finnes finner historiske kort uten å bruke kalenderregler") {
            val kort = skattekort(inntektsaar = 2000)
            jdbi.inTransaction<Unit, Exception> { handle ->
                SkattekortRepository.lagre(handle, kort, "test")
                SkattekortRepository.finnes(handle, Personidentifikator(kort.personident), Year.of(2000)) shouldBe true
            }
        }

        test("finnes lar databasefeil fra en lukket forbindelse forplante seg") {
            val handle = jdbi.open()
            handle.close()
            shouldThrow<UnableToCreateStatementException> {
                SkattekortRepository.finnes(handle, Personidentifikator("00000000000"), Year.of(2026))
            }
        }

        test("oppretter et tomt skjema med gjeldende migrering") {
            jdbi.useHandle<Exception> { handle ->
                listOf("skattekortmottak.skattekort", "skattekortmottak.forskuddstrekk").forEach { tabell ->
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

        fun utenIder(skattekort: Skattekort): Skattekort = skattekort.copy(id = null, forskuddsTrekk = skattekort.forskuddsTrekk.map { it.copy(id = null) })

        fun les(id: SkattekortId): Skattekort? = jdbi.inTransaction<Skattekort?, Exception> { SkattekortRepository.les(it, id) }

        fun les(
            personident: String,
            inntektsaar: Int,
        ): List<Skattekort> = jdbi.inTransaction<List<Skattekort>, Exception> { SkattekortRepository.les(it, personident, inntektsaar) }

        test("lagrer alle felter på skattekort og forskuddstrekk i rekkefølge") {
            val input = skattekort()
            val id = lagre(input, " z123456 ")

            val lest = checkNotNull(les(id))
            lest.id shouldBe id
            utenIder(lest) shouldBe input

            jdbi.useHandle<Exception> { handle ->
                handle
                    .createQuery("SELECT tilleggsopplysning FROM skattekortmottak.skattekort WHERE id = :id")
                    .bind("id", id.id)
                    .mapTo(String::class.java)
                    .one() shouldBe
                    """["kildeskattPaaLoenn","oppholdPaaSvalbard","kildeskattpensjonist","oppholdITiltakssone"]"""
                handle
                    .createQuery("SELECT bruker FROM skattekortmottak.forskuddstrekk ORDER BY id")
                    .mapTo(String::class.java)
                    .list() shouldBe listOf(" z123456 ", " z123456 ", " z123456 ")
                handle
                    .createQuery("SELECT skattekort_id FROM skattekortmottak.forskuddstrekk ORDER BY id")
                    .mapTo(Long::class.java)
                    .list() shouldBe listOf(id.id, id.id, id.id)
            }
            antall("skattekortmottak.skattekort") shouldBe 1L
            antall("skattekortmottak.forskuddstrekk") shouldBe 3L
        }

        test("lagrer tom tilleggsopplysning som tom JSON-liste og skattekort uten barn") {
            val input =
                skattekort().copy(
                    tilleggsopplysning = emptySet(),
                    identifikator = null,
                    utstedtDato = null,
                    forskuddsTrekk = emptyList(),
                )
            val id = lagre(input)

            les(id) shouldBe input.copy(id = id)

            jdbi.withHandle<Unit, Exception> { handle ->
                handle
                    .createQuery("SELECT tilleggsopplysning FROM skattekortmottak.skattekort WHERE id = :id")
                    .bind("id", id.id)
                    .mapTo(String::class.java)
                    .one() shouldBe "[]"
                handle
                    .createQuery("SELECT identifikator IS NULL AND utstedt_dato IS NULL FROM skattekortmottak.skattekort")
                    .mapTo(Boolean::class.java)
                    .one() shouldBe true
            }
            antall("skattekortmottak.forskuddstrekk") shouldBe 0L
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
            antall("skattekortmottak.skattekort") shouldBe 2L
            antall("skattekortmottak.forskuddstrekk") shouldBe 6L
        }

        test("avviser skattekort med id før noe skrives") {
            shouldThrow<IllegalArgumentException> { lagre(skattekort(id = SkattekortId(1))) }
            antall("skattekortmottak.skattekort") shouldBe 0L
            antall("skattekortmottak.forskuddstrekk") shouldBe 0L
        }

        test("avviser forskuddstrekk med id før noe skrives") {
            val medId = barn().let { listOf(it[0], it[1].copy(id = ForskuddstrekkId(7)), it[2]) }
            shouldThrow<IllegalArgumentException> { lagre(skattekort(forskuddsTrekk = medId)) }
            antall("skattekortmottak.skattekort") shouldBe 0L
            antall("skattekortmottak.forskuddstrekk") shouldBe 0L
        }

        listOf(1899, 10000).forEach { aar ->
            test("avviser inntektsår $aar før noe skrives") {
                shouldThrow<IllegalArgumentException> { lagre(skattekort(inntektsaar = aar)) }
                antall("skattekortmottak.skattekort") shouldBe 0L
                antall("skattekortmottak.forskuddstrekk") shouldBe 0L
            }
        }

        listOf(1900, 9999).forEach { aar ->
            test("godtar inntektsår $aar på grensen") {
                lagre(skattekort(inntektsaar = aar))
                antall("skattekortmottak.skattekort") shouldBe 1L
            }
        }

        listOf("", "   ").forEach { bruker ->
            test("avviser blank bruker '$bruker' før noe skrives") {
                shouldThrow<IllegalArgumentException> { lagre(skattekort(), bruker) }
                shouldThrow<IllegalArgumentException> { lagre(skattekort(forskuddsTrekk = emptyList()), bruker) }
                antall("skattekortmottak.skattekort") shouldBe 0L
                antall("skattekortmottak.forskuddstrekk") shouldBe 0L
            }
        }
        test("leser komplett aggregat med id-er og alle felter") {
            val input = skattekort()
            val id = lagre(input)

            val lest = les(id)!!

            lest.id shouldBe id
            utenIder(lest) shouldBe input
            lest.forskuddsTrekk.forEach { it.id shouldNotBe null }
            lest.forskuddsTrekk.map { it.id }.toSet() shouldHaveSize 3
            lest.forskuddsTrekk
                .map { it.id!!.id }
                .zipWithNext()
                .forEach { (a, b) -> (a < b) shouldBe true }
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
                    handle.createQuery("SELECT count(*) FROM skattekortmottak.skattekort").mapTo(Long::class.java).one() shouldBe 0L
                    handle.createQuery("SELECT count(*) FROM skattekortmottak.forskuddstrekk").mapTo(Long::class.java).one() shouldBe 0L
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
                        .createQuery("SELECT type_forskuddstrekk, trekkode FROM skattekortmottak.forskuddstrekk ORDER BY id")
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
            oppdater("UPDATE skattekortmottak.skattekort SET tilleggsopplysning = NULL")

            les(id)!!.tilleggsopplysning.shouldBeEmpty()
            les("01020304050", 2026).single().tilleggsopplysning.shouldBeEmpty()
        }

        listOf("{", "null", """["ukjent"]""", """{"a":1}""").forEach { json ->
            test("feiler ved ugyldig lagret tilleggsopplysning '$json' med begge lesemetoder") {
                val id = lagre(skattekort())
                oppdater("UPDATE skattekortmottak.skattekort SET tilleggsopplysning = ?", json)

                val erIllegalArgumentEllerState = { e: Throwable -> e is IllegalArgumentException || e is IllegalStateException }
                erIllegalArgumentEllerState(shouldThrow<RuntimeException> { les(id) }) shouldBe true
                erIllegalArgumentEllerState(shouldThrow<RuntimeException> { les("01020304050", 2026) }) shouldBe true
            }
        }

        listOf("type_forskuddstrekk", "trekkode").forEach { kolonne ->
            test("feiler ved ukjent lagret $kolonne med begge lesemetoder") {
                val id = lagre(skattekort())
                oppdater("UPDATE skattekortmottak.forskuddstrekk SET $kolonne = 'ukjent' WHERE id = (SELECT min(id) FROM skattekortmottak.forskuddstrekk)")

                shouldThrow<IllegalStateException> { les(id) }
                shouldThrow<IllegalStateException> { les("01020304050", 2026) }
            }
        }

        test("duplikat av type og trekkode ruller tilbake hele transaksjonen til kalleren") {
            val duplikat = barn().let { listOf(it[0], it[0]) }
            shouldThrow<UnableToExecuteStatementException> {
                jdbi.useTransaction<Exception> { handle -> SkattekortRepository.lagre(handle, skattekort(forskuddsTrekk = duplikat), "z123456") }
            }
            antall("skattekortmottak.skattekort") shouldBe 0L
            antall("skattekortmottak.forskuddstrekk") shouldBe 0L
        }

        test("kallerens unntak etter vellykket lagring ruller tilbake alle rader") {
            shouldThrow<IllegalStateException> {
                jdbi.useTransaction<Exception> { handle ->
                    SkattekortRepository.lagre(handle, skattekort(), "z123456")
                    throw IllegalStateException("kaller feilet")
                }
            }
            antall("skattekortmottak.skattekort") shouldBe 0L
            antall("skattekortmottak.forskuddstrekk") shouldBe 0L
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
                                .createQuery("SELECT tidspkt_reg FROM skattekortmottak.skattekort WHERE id = :id")
                                .bind("id", id.id)
                                .map { rs, _ -> rs.getObject(1, OffsetDateTime::class.java).toInstant() }
                                .one()
                        val barn =
                            handle
                                .createQuery("SELECT tidspkt_reg FROM skattekortmottak.forskuddstrekk WHERE skattekort_id = :id ORDER BY id")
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
