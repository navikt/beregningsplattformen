package apps.beregningsplattform.skattekortmottak.intern

import java.sql.SQLException
import java.time.Year
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import libs.domene.identifikator.Personidentifikator
import org.jdbi.v3.core.statement.UnableToExecuteStatementException

class SkattekortBestillingRepositoryTest :
    FunSpec({
        val testdatabase = lazy { SkattekortTestdatabase() }
        val db by testdatabase
        val fnr = Personidentifikator("00000000001")
        val year = Year.of(2026)

        beforeSpec { db.migrer() }
        beforeEach { db.toem() }
        afterSpec { if (testdatabase.isInitialized()) db.close() }

        test("gjentatt bestilling gir én rad og beholder registreringstidspunktet") {
            db.jdbi.inTransaction<Unit, Exception> {
                SkattekortBestillingRepository.registrer(it, fnr, year)
            }

            fun rad(): String =
                db.jdbi.withHandle<String, Exception> {
                    it.createQuery("SELECT row_to_json(b)::text FROM skattekortmottak.bestilling b").mapTo(String::class.java).one()
                }

            val opprinnelig = rad()
            db.jdbi.inTransaction<Unit, Exception> {
                SkattekortBestillingRepository.registrer(it, fnr, year)
            }
            rad() shouldBe opprinnelig
            db.bestillinger() shouldBe listOf(fnr.identifikator to year.value)
        }

        test("ulike personer og år får hver sin bestilling") {
            val annenPerson = Personidentifikator("00000000002")
            val annetÅr = year.plusYears(1)
            db.jdbi.inTransaction<Unit, Exception> {
                SkattekortBestillingRepository.registrer(it, fnr, year)
                SkattekortBestillingRepository.registrer(it, fnr, annetÅr)
                SkattekortBestillingRepository.registrer(it, annenPerson, year)
            }
            db.bestillinger().shouldContainExactlyInAnyOrder(
                fnr.identifikator to year.value,
                fnr.identifikator to annetÅr.value,
                annenPerson.identifikator to year.value,
            )
        }

        test("bestillingen rulles tilbake sammen med kallers transaksjon") {
            shouldThrow<AvbruttTransaksjon> {
                db.jdbi.inTransaction<Unit, Exception> { handle ->
                    SkattekortBestillingRepository.registrer(handle, fnr, year)
                    handle.createQuery("SELECT count(*) FROM skattekortmottak.bestilling").mapTo(Long::class.java).one() shouldBe 1L
                    throw AvbruttTransaksjon()
                }
            }
            db.bestillinger().shouldBeEmpty()
        }

        test("registrer avviser ugyldig personident og år før den bruker forbindelsen") {
            val handle = db.jdbi.open()
            handle.close()
            shouldThrow<IllegalArgumentException> {
                SkattekortBestillingRepository.registrer(handle, Personidentifikator("kort"), year)
            }.message shouldBe "Personident må bestå av 11 sifre"
            shouldThrow<IllegalArgumentException> {
                SkattekortBestillingRepository.registrer(handle, fnr, Year.of(1899))
            }.message shouldBe "Ugyldig inntektsår"
            db.bestillinger().shouldBeEmpty()
        }

        listOf(
            Triple("for kort personident", "'123', 2026", "23514"),
            Triple("personident med bokstaver", "'a0000000000', 2026", "23514"),
            Triple("år før 1900", "'00000000001', 1899", "23514"),
            Triple("år etter 9999", "'00000000001', 10000", "23514"),
            Triple("manglende personident", "NULL, 2026", "23502"),
            Triple("manglende år", "'00000000001', NULL", "23502"),
        ).forEach { (tilfelle, verdier, sqlState) ->
            test("databasen avviser $tilfelle") {
                val feil =
                    shouldThrow<UnableToExecuteStatementException> {
                        db.jdbi.inTransaction<Unit, Exception> {
                            it.execute("INSERT INTO skattekortmottak.bestilling (personident, inntektsaar) VALUES ($verdier)")
                        }
                    }
                (feil.cause as SQLException).sqlState shouldBe sqlState
                db.bestillinger().shouldBeEmpty()
            }
        }

        test("databasen avviser duplikat ved direkte innsetting") {
            val sql = "INSERT INTO skattekortmottak.bestilling (personident, inntektsaar) VALUES ('00000000001', 2026)"
            val feil =
                shouldThrow<UnableToExecuteStatementException> {
                    db.jdbi.inTransaction<Unit, Exception> {
                        it.execute(sql)
                        it.execute(sql)
                    }
                }
            (feil.cause as SQLException).sqlState shouldBe "23505"
            db.bestillinger().shouldBeEmpty()
        }

        test("oppgradering fra V1 bevarer eksisterende skattekort og gjør det mulig å registrere bestillinger") {
            SkattekortTestdatabase().use { oppgradering ->
                oppgradering.migrer(tilVersjon = "1")
                oppgradering.jdbi.useHandle<Exception> {
                    it.execute(
                        """
                        WITH kort AS (
                            INSERT INTO skattekortmottak.skattekort (personident, inntektsaar, kilde)
                            VALUES (?, ?, 'test') RETURNING id
                        )
                        INSERT INTO skattekortmottak.forskuddstrekk (skattekort_id, type_forskuddstrekk, trekkode, prosentsats, bruker, tidspkt_reg)
                        SELECT id, 'prosent', 'loennFraNAV', 25, 'test', now() FROM kort
                        """.trimIndent(),
                        fnr.identifikator,
                        year.value,
                    )
                }

                oppgradering.migrer()

                oppgradering.jdbi.inTransaction<Unit, Exception> {
                    SkattekortRepository.finnes(it, fnr, year) shouldBe true
                    SkattekortBestillingRepository.registrer(it, fnr, year.plusYears(1))
                }
                oppgradering.bestillinger() shouldBe listOf(fnr.identifikator to year.plusYears(1).value)
            }
        }

        test("to samtidige transaksjoner registrerer samme nøkkel uten duplikat") {
            val start = CyclicBarrier(2)
            val pool = Executors.newFixedThreadPool(2)
            try {
                val resultater =
                    (1..2).map {
                        pool.submit(
                            Callable {
                                db.jdbi.inTransaction<Unit, Exception> { handle ->
                                    handle.execute("SET LOCAL statement_timeout = '10s'")
                                    start.await(5, TimeUnit.SECONDS)
                                    SkattekortBestillingRepository.registrer(handle, fnr, year)
                                }
                            },
                        )
                    }
                resultater.forEach { it.get(15, TimeUnit.SECONDS) }
                db.bestillinger() shouldBe listOf(fnr.identifikator to year.value)
            } finally {
                pool.shutdownNow()
            }
        }
    })

private class AvbruttTransaksjon : RuntimeException()
