package apps.beregningsplattform.skattekortmottak.intern

import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId

import apps.beregningsplattform.skattekortmottak.SkattekortInternalService
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.time.withConstantNow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import libs.domene.identifikator.Personidentifikator

private val oslo = ZoneId.of("Europe/Oslo")

private data class Tilfelle(
    val dato: String,
    val forespurtAar: Int,
    val kort: Set<Int> = emptySet(),
    val eksisterendeBestillinger: Set<Int> = emptySet(),
    val forventet: Set<Int>,
)

class SkattekortInternalServiceTest :
    FunSpec({
        val testdatabase = lazy { SkattekortTestdatabase() }
        val db by testdatabase
        val fnr = Personidentifikator("00000000000")
        val aar = Year.of(2026)

        val service = SkattekortInternalService()

        fun forventBestillinger(forventedeAar: Set<Int>) {
            db.bestillinger().shouldContainExactlyInAnyOrder(forventedeAar.map { fnr.identifikator to it })
        }

        beforeSpec { db.migrer() }
        beforeEach { db.toem() }
        afterSpec { if (testdatabase.isInitialized()) db.close() }

        listOf(
            Tilfelle("2026-12-16", 2025, forventet = emptySet()),
            Tilfelle("2026-12-14", 2026, forventet = setOf(2026)),
            Tilfelle("2026-12-15", 2026, forventet = setOf(2026)),
            Tilfelle("2026-12-16", 2026, forventet = setOf(2026, 2027)),
            Tilfelle("2026-12-16", 2026, kort = setOf(2026), forventet = setOf(2027)),
            Tilfelle("2026-12-16", 2026, kort = setOf(2027), forventet = setOf(2026)),
            Tilfelle("2026-12-16", 2026, kort = setOf(2026, 2027), forventet = emptySet()),
            Tilfelle("2026-12-16", 2026, eksisterendeBestillinger = setOf(2026), forventet = setOf(2026, 2027)),
            Tilfelle("2026-12-16", 2026, eksisterendeBestillinger = setOf(2027), forventet = setOf(2026, 2027)),
            Tilfelle("2026-12-16", 2026, eksisterendeBestillinger = setOf(2026, 2027), forventet = setOf(2026, 2027)),
            Tilfelle("2026-01-01", 2028, forventet = setOf(2028)),
        ).forEach { tilfelle ->
            test("bestiller bare manglende år for $tilfelle") {
                val tidspunkt = LocalDate.parse(tilfelle.dato).atStartOfDay(oslo).toInstant()
                db.jdbi.inTransaction<Unit, Exception> { handle ->
                    tilfelle.kort.forEach {
                        handle.execute(
                            """
                            WITH kort AS (
                                INSERT INTO skattekortmottak.skattekort (personident, inntektsaar, kilde)
                                VALUES (?, ?, 'test') RETURNING id
                            )
                            INSERT INTO skattekortmottak.forskuddstrekk (skattekort_id, type_forskuddstrekk, trekkode, prosentsats, bruker, tidspkt_reg)
                            SELECT id, 'prosent', 'loennFraNAV', 25, 'test', now() FROM kort
                            """.trimIndent(),
                            fnr.identifikator,
                            it,
                        )
                    }
                    tilfelle.eksisterendeBestillinger.forEach {
                        SkattekortBestillingRepository.registrer(handle, fnr, Year.of(it))
                    }
                    withConstantNow(tidspunkt) {
                        service.bestillSkattekort(handle, fnr, Year.of(tilfelle.forespurtAar))
                    }
                }
                forventBestillinger(tilfelle.forventet)
            }
        }

        test("avviser åpen forbindelse uten aktiv transaksjon") {
            db.jdbi.useHandle<Exception> { handle ->
                shouldThrow<IllegalStateException> { service.bestillSkattekort(handle, fnr, aar) }
            }
            db.bestillinger().shouldBeEmpty()
        }

        test("avviser lukket forbindelse") {
            val handle = db.jdbi.open()
            handle.close()
            shouldThrow<IllegalStateException> {
                service.bestillSkattekort(handle, fnr, aar)
            }.message shouldBe "Skattekortbestilling krever et aapent handle med aktiv transaksjon"
        }

        test("avviser ugyldig personident") {
            db.jdbi.inTransaction<Unit, Exception> { handle ->
                shouldThrow<IllegalArgumentException> {
                    service.bestillSkattekort(handle, Personidentifikator("kort"), aar)
                }
            }
            db.bestillinger().shouldBeEmpty()
        }

        listOf(
            "2026-12-15T22:59:59Z" to setOf(2026),
            "2026-12-15T23:00:00Z" to setOf(2026, 2027),
            "2026-12-31T23:00:00Z" to emptySet(),
        ).forEach { (tidspunkt, forventet) ->
            test("bruker Oslo-dato ved UTC-tidspunkt $tidspunkt") {
                db.jdbi.inTransaction<Unit, Exception> { handle ->
                    withConstantNow(Instant.parse(tidspunkt)) {
                        service.bestillSkattekort(handle, fnr, aar)
                    }
                }
                forventBestillinger(forventet)
            }
        }
    })
