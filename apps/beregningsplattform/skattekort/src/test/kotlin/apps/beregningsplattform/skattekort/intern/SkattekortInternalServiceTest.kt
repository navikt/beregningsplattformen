package apps.beregningsplattform.skattekort.intern

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Year
import java.time.ZoneId

import apps.beregningsplattform.skattekort.SkattekortInternalService
import domene.identifikator.Personidentifikator
import domene.skattekort.Skattekort
import domene.skattekort.Tilleggsopplysning
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.time.withConstantNow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe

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

        fun kort(inntektsaar: Int) =
            Skattekort(
                personident = fnr.identifikator,
                inntektsaar = inntektsaar,
                kilde = "test",
                identifikator = inntektsaar,
                utstedtDato = null,
            )

        test("henter siste svar for personen for beregningsåret, også uten forskuddstrekk") {
            db.jdbi.inTransaction<Unit, Exception> { handle ->
                SkattekortRepository.lagre(handle, kort(2026), "test")
                val opplysning = Tilleggsopplysning.OPPHOLD_PAA_SVALBARD
                val siste =
                    SkattekortRepository.lagre(
                        handle,
                        kort(2026).copy(identifikator = null, tilleggsopplysning = setOf(opplysning)),
                        "test",
                    )
                SkattekortRepository.lagre(handle, kort(2026).copy(personident = "11111111111"), "test")

                val svar = service.hentSkattekort(handle, fnr, LocalDateTime.of(2026, 6, 1, 0, 0))
                svar?.id shouldBe siste
                svar?.tilleggsopplysning shouldBe setOf(opplysning)
            }
        }

        test("bruker forrige års svar bare i januar og bare hvis årets svar mangler") {
            db.jdbi.inTransaction<Unit, Exception> { handle ->
                val januar = LocalDateTime.of(2026, 1, 31, 23, 59)
                service.hentSkattekort(handle, fnr, januar) shouldBe null

                val fjorarets = SkattekortRepository.lagre(handle, kort(2025), "test")
                service.hentSkattekort(handle, fnr, januar)?.id shouldBe fjorarets
                service.hentSkattekort(handle, fnr, LocalDateTime.of(2026, 2, 1, 0, 0)) shouldBe null

                val aarets = SkattekortRepository.lagre(handle, kort(2026).copy(identifikator = null), "test")
                service.hentSkattekort(handle, fnr, januar)?.id shouldBe aarets
            }
        }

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
                            "INSERT INTO skattekort.skattekort (personident, inntektsaar, kilde) VALUES (?, ?, 'test')",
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
