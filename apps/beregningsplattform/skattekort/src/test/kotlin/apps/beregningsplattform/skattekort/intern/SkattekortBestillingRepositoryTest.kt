package apps.beregningsplattform.skattekort.intern

import java.sql.SQLException
import java.time.OffsetDateTime
import java.time.Year
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

import domene.identifikator.Personidentifikator
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.jdbi.v3.core.Handle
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
                    it.createQuery("SELECT row_to_json(b)::text FROM skattekort.bestilling b").mapTo(String::class.java).one()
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
                    handle.createQuery("SELECT count(*) FROM skattekort.bestilling").mapTo(Long::class.java).one() shouldBe 1L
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
                            it.execute("INSERT INTO skattekort.bestilling (personident, inntektsaar) VALUES ($verdier)")
                        }
                    }
                (feil.cause as SQLException).sqlState shouldBe sqlState
                db.bestillinger().shouldBeEmpty()
            }
        }

        test("databasen avviser duplikat ved direkte innsetting") {
            val sql = "INSERT INTO skattekort.bestilling (personident, inntektsaar) VALUES ('00000000001', 2026)"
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
                        "INSERT INTO skattekort.skattekort (personident, inntektsaar, kilde) VALUES (?, ?, 'test')",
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

        test("oppgradering fra V2 gjør en eksisterende bestilling klar for utsending") {
            SkattekortTestdatabase().use { oppgradering ->
                oppgradering.migrer(tilVersjon = "2")
                oppgradering.jdbi.useHandle<Exception> {
                    SkattekortBestillingRepository.registrer(it, fnr, year)
                }

                oppgradering.migrer(tilVersjon = "4")
                oppgradering.jdbi.withHandle<Boolean, Exception> {
                    it
                        .createQuery(
                            """
                            SELECT sendt_tidspunkt IS NULL AND neste_forsoek <= now()
                                AND antall_forsoek = 0 AND lease_token IS NULL AND lease_utloeper IS NULL
                            FROM skattekort.bestilling
                            """.trimIndent(),
                        ).mapTo(Boolean::class.javaObjectType)
                        .one()
                } shouldBe true

                fun indeksGyldig(): Boolean? =
                    oppgradering.jdbi.withHandle<Boolean?, Exception> {
                        it
                            .createQuery(
                                """
                                SELECT indisvalid FROM pg_index
                                WHERE indexrelid = to_regclass('skattekort.bestilling_usendt_idx')
                                """.trimIndent(),
                            ).mapTo(Boolean::class.javaObjectType)
                            .findOne()
                            .orElse(null)
                    }

                indeksGyldig() shouldBe null
                oppgradering.migrer(tilVersjon = "4.1")
                indeksGyldig() shouldBe true
            }
        }

        fun plukk(): PlukketSkattekortbestilling? = db.jdbi.inTransaction<PlukketSkattekortbestilling?, Exception> { SkattekortBestillingRepository.plukk(it) }

        test("konkurrerende plukk hopper over raden som allerede er låst") {
            val nesteAar = year.plusYears(1)
            db.jdbi.inTransaction<Unit, Exception> { tx ->
                SkattekortBestillingRepository.registrer(tx, fnr, year)
                SkattekortBestillingRepository.registrer(tx, fnr, nesteAar)
            }

            val pool = Executors.newSingleThreadExecutor()
            try {
                db.jdbi.inTransaction<Unit, Exception> { tx ->
                    val forste = checkNotNull(SkattekortBestillingRepository.plukk(tx))
                    val andre =
                        pool
                            .submit(
                                Callable {
                                    db.jdbi.inTransaction<PlukketSkattekortbestilling?, Exception> { konkurrerendeTx ->
                                        konkurrerendeTx.execute("SET LOCAL statement_timeout = '5s'")
                                        SkattekortBestillingRepository.plukk(konkurrerendeTx)
                                    }
                                },
                            ).get(10, TimeUnit.SECONDS)

                    forste.inntektsaar shouldBe year.value
                    checkNotNull(andre).inntektsaar shouldBe nesteAar.value
                    andre.id shouldNotBe forste.id
                    andre.leaseToken shouldNotBe forste.leaseToken
                }
                plukk() shouldBe null
            } finally {
                pool.shutdownNow()
            }
        }

        test("plukk sorterer på neste forsøk før id") {
            db.jdbi.inTransaction<Unit, Exception> { tx ->
                SkattekortBestillingRepository.registrer(tx, fnr, year)
                SkattekortBestillingRepository.registrer(tx, fnr, year.plusYears(1))
                SkattekortBestillingRepository.registrer(tx, fnr, year.plusYears(2))
                tx.execute(
                    "UPDATE skattekort.bestilling SET neste_forsoek = now() - INTERVAL '1 minute' WHERE inntektsaar > ?",
                    year.value,
                )
            }

            listOf(plukk()?.inntektsaar, plukk()?.inntektsaar, plukk()?.inntektsaar) shouldBe
                listOf(year.value + 1, year.value + 2, year.value)
        }

        test("plukk gir en lease på 60 sekunder og ny token etter utløp") {
            db.jdbi.useHandle<Exception> { SkattekortBestillingRepository.registrer(it, fnr, year) }
            val forste =
                db.jdbi.inTransaction<PlukketSkattekortbestilling, Exception> { tx ->
                    val bestilling = checkNotNull(SkattekortBestillingRepository.plukk(tx))
                    tx
                        .createQuery(
                            """
                            SELECT lease_utloeper BETWEEN now() + INTERVAL '60 seconds'
                                AND clock_timestamp() + INTERVAL '60 seconds'
                            FROM skattekort.bestilling
                            """.trimIndent(),
                        ).mapTo(Boolean::class.javaObjectType)
                        .one() shouldBe true
                    bestilling
                }
            plukk() shouldBe null
            db.jdbi.useHandle<Exception> { utlopLease(it, forste.id) }

            val ny = checkNotNull(plukk())
            ny.id shouldBe forste.id
            ny.personident shouldBe fnr.identifikator
            ny.inntektsaar shouldBe year.value
            ny.leaseToken shouldNotBe forste.leaseToken
        }

        test("leaseperioden starter etter venting på en DDL-lås") {
            db.jdbi.useHandle<Exception> { SkattekortBestillingRepository.registrer(it, fnr, year) }
            val pool = Executors.newSingleThreadExecutor()
            try {
                db.jdbi.open().use { ddl ->
                    ddl.begin()
                    ddl.execute("ALTER TABLE skattekort.bestilling ALTER COLUMN antall_forsoek SET DEFAULT 0")
                    val plukket =
                        pool.submit(
                            Callable {
                                // Én protokollmelding, slik at låseventingen inngår i samme statement_timestamp.
                                db.jdbiMedEnkelProtokoll().inTransaction<PlukketSkattekortbestilling?, Exception> { tx ->
                                    tx.execute("SET LOCAL statement_timeout = '5s'")
                                    SkattekortBestillingRepository.plukk(tx)
                                }
                            },
                        )

                    val frist = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                    while (!ddl
                            .createQuery(
                                """
                                SELECT EXISTS (
                                    SELECT 1 FROM pg_locks
                                    WHERE relation = 'skattekort.bestilling'::regclass
                                        AND NOT granted
                                        AND pg_backend_pid() = ANY(pg_blocking_pids(pid))
                                )
                                """.trimIndent(),
                            ).mapTo(Boolean::class.javaObjectType)
                            .one()
                    ) {
                        check(System.nanoTime() < frist) { "Plukk ventet ikke på DDL-låsen" }
                        Thread.sleep(10)
                    }
                    ddl.execute("SELECT pg_sleep(0.05)")
                    val foerFrigivelse = ddl.createQuery("SELECT clock_timestamp()").mapTo(OffsetDateTime::class.java).one()
                    ddl.rollback()

                    val bestilling = checkNotNull(plukket.get(5, TimeUnit.SECONDS))
                    ddl
                        .createQuery(
                            """
                            SELECT lease_utloeper - :foerFrigivelse >= INTERVAL '60 seconds'
                            FROM skattekort.bestilling WHERE id = :id
                            """.trimIndent(),
                        ).bind("foerFrigivelse", foerFrigivelse)
                        .bind("id", bestilling.id)
                        .mapTo(Boolean::class.javaObjectType)
                        .one() shouldBe true
                }
            } finally {
                pool.shutdownNow()
            }
        }

        test("gammel token kan verken kvittere eller utsette etter at en annen har overtatt") {
            db.jdbi.useHandle<Exception> { SkattekortBestillingRepository.registrer(it, fnr, year) }
            val gammel = checkNotNull(plukk())
            db.jdbi.useHandle<Exception> { utlopLease(it, gammel.id) }
            val ny = checkNotNull(plukk())

            db.jdbi.inTransaction<Unit, Exception> { tx ->
                SkattekortBestillingRepository.markerSendt(tx, gammel) shouldBe false
                SkattekortBestillingRepository.utsett(tx, gammel) shouldBe false
                SkattekortBestillingRepository.markerSendt(tx, ny.copy(id = ny.id + 1)) shouldBe false
                SkattekortBestillingRepository.utsett(tx, ny.copy(id = ny.id + 1)) shouldBe false
                SkattekortBestillingRepository.markerSendt(tx, ny) shouldBe true
            }
        }

        test("utsatt bestilling får doblet ventetid opp til 15 minutter uten å blokkere køen") {
            val nesteAar = year.plusYears(1)
            db.jdbi.inTransaction<Unit, Exception> { tx ->
                SkattekortBestillingRepository.registrer(tx, fnr, year)
                SkattekortBestillingRepository.registrer(tx, fnr, nesteAar)
            }
            var bestilling = checkNotNull(plukk())
            val forsteId = bestilling.id
            // Eieren kan fortsatt utsette bestillingen hvis ingen har overtatt leasen.
            db.jdbi.useHandle<Exception> { utlopLease(it, forsteId) }

            val ventetider = listOf(30, 60, 120, 240, 480, 900, 900)
            ventetider.forEachIndexed { index, sekunder ->
                val forsok = index + 1
                bestilling.id shouldBe forsteId
                db.jdbi.inTransaction<Unit, Exception> { tx ->
                    SkattekortBestillingRepository.utsett(tx, bestilling) shouldBe true
                    tx
                        .createQuery(
                            """
                            SELECT antall_forsoek = :forsok AND lease_token IS NULL AND lease_utloeper IS NULL
                                AND sendt_tidspunkt IS NULL
                                AND neste_forsoek BETWEEN now() + make_interval(secs => :sekunder)
                                    AND clock_timestamp() + make_interval(secs => :sekunder)
                            FROM skattekort.bestilling WHERE id = :id
                            """.trimIndent(),
                        ).bind("forsok", forsok)
                        .bind("sekunder", sekunder)
                        .bind("id", forsteId)
                        .mapTo(Boolean::class.javaObjectType)
                        .one() shouldBe true
                }
                if (index == 0) plukk()?.inntektsaar shouldBe nesteAar.value
                plukk() shouldBe null
                if (forsok < ventetider.size) {
                    db.jdbi.useHandle<Exception> {
                        it.execute("UPDATE skattekort.bestilling SET neste_forsoek = now() WHERE id = ?", forsteId)
                    }
                    bestilling = checkNotNull(plukk())
                }
            }
        }

        test("sendt bestilling beholdes og kan ikke registreres på nytt") {
            db.jdbi.useHandle<Exception> { SkattekortBestillingRepository.registrer(it, fnr, year) }
            val bestilling = checkNotNull(plukk())
            db.jdbi.inTransaction<Unit, Exception> { tx ->
                utlopLease(tx, bestilling.id)
                SkattekortBestillingRepository.markerSendt(tx, bestilling) shouldBe true
                SkattekortBestillingRepository.markerSendt(tx, bestilling) shouldBe false
                SkattekortBestillingRepository.registrer(tx, fnr, year)
                tx
                    .createQuery(
                        """
                        SELECT sendt_tidspunkt BETWEEN now() AND clock_timestamp()
                            AND lease_token IS NULL AND lease_utloeper IS NULL AND antall_forsoek = 0
                        FROM skattekort.bestilling WHERE id = :id
                        """.trimIndent(),
                    ).bind("id", bestilling.id)
                    .mapTo(Boolean::class.javaObjectType)
                    .one() shouldBe true
            }
            db.bestillinger() shouldBe listOf(fnr.identifikator to year.value)
            plukk() shouldBe null
        }

        test("køstatus teller alle usendte bestillinger også når de ikke kan plukkes") {
            db.jdbi.inTransaction<Unit, Exception> { tx ->
                SkattekortBestillingRepository.koestatus(tx) shouldBe SkattekortKoestatus(0L, 0.0)
                for (offset in 0L..2L) SkattekortBestillingRepository.registrer(tx, fnr, year.plusYears(offset))
                val sendt = checkNotNull(SkattekortBestillingRepository.plukk(tx))
                SkattekortBestillingRepository.markerSendt(tx, sendt) shouldBe true
                tx.execute("UPDATE skattekort.bestilling SET tidspkt_reg = now() - INTERVAL '1 day' WHERE id = ?", sendt.id)
                val utsatt = checkNotNull(SkattekortBestillingRepository.plukk(tx))
                SkattekortBestillingRepository.utsett(tx, utsatt) shouldBe true
                tx.execute("UPDATE skattekort.bestilling SET tidspkt_reg = now() - INTERVAL '2 minutes' WHERE id = ?", utsatt.id)
                checkNotNull(SkattekortBestillingRepository.plukk(tx))
                SkattekortBestillingRepository.plukk(tx) shouldBe null

                val status = SkattekortBestillingRepository.koestatus(tx)
                status.antall shouldBe 2L
                (status.eldsteSekunder in 120.0..130.0) shouldBe true
            }
        }
    })

private class AvbruttTransaksjon : RuntimeException()

private fun utlopLease(
    tx: Handle,
    id: Long,
) {
    tx.execute("UPDATE skattekort.bestilling SET lease_utloeper = now() - INTERVAL '1 second' WHERE id = ?", id)
}
