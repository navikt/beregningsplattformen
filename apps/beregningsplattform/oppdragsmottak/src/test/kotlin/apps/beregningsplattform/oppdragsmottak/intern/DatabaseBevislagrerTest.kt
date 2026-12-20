package apps.beregningsplattform.oppdragsmottak.intern

import java.time.Instant
import java.time.Year

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.domene.identifikator.Personidentifikator
import libs.oppdrag.Oppdrag
import org.flywaydb.core.Flyway
import org.jdbi.v3.core.Handle
import org.jdbi.v3.core.Jdbi
import org.testcontainers.containers.PostgreSQLContainer

class DatabaseBevislagrerTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        var dataSource: HikariDataSource? = null
        lateinit var jdbi: Jdbi
        val xml = checkNotNull(javaClass.getResource("/NyttOppdragDP.xml")).readText()
        val oppdrag = Oppdrag.fraXml(xml).shouldBeInstanceOf<Oppdrag.Utbetaling>()
        val innsending = Bevis(xml, "test", Instant.EPOCH)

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
                .schemas("oppdragsmottak")
                .locations("classpath:db/migration/oppdragmottak")
                .load()
                .migrate()
            jdbi = Jdbi.create(database)
            jdbi.useHandle<Exception> {
                it.execute("CREATE TABLE bestillingsprobe (personident VARCHAR(11) NOT NULL, inntektsaar INTEGER NOT NULL)")
            }
        }

        afterSpec {
            try {
                dataSource?.close()
            } finally {
                postgres.stop()
            }
        }

        beforeEach {
            jdbi.useHandle<Exception> {
                it.execute("TRUNCATE bestillingsprobe, oppdragsmottak.avvist, oppdragsmottak.akseptert, oppdragsmottak.bevistabell")
            }
        }

        val transaction: (Handle.() -> Unit) -> Unit = { block ->
            jdbi.useTransaction<Exception> { block(it) }
        }

        fun Handle.antall(tabell: String): Long = createQuery("SELECT count(*) FROM $tabell").mapTo(Long::class.java).one()

        fun Handle.transaksjonsId(): Long = createQuery("SELECT txid_current()").mapTo(Long::class.java).one()

        fun Handle.registrerBestilling(
            fnr: Personidentifikator,
            aar: Year,
        ) {
            execute("INSERT INTO bestillingsprobe VALUES (?, ?)", fnr.identifikator, aar.value)
        }

        test("feil ved bestilling ruller tilbake aksept og bestilling, men beholder beviset") {
            val feil = IllegalStateException("Feil etter registrering")
            val lagrer =
                DatabaseOppdragslagrer(transaction) { tx, fnr, aar ->
                    tx.isInTransaction shouldBe true
                    tx.registrerBestilling(fnr, aar)
                    throw feil
                }
            val bevisId = lagrer.lagreBevis(innsending)

            shouldThrow<IllegalStateException> { lagrer.lagreOppdrag(bevisId, oppdrag) } shouldBe feil

            jdbi.useHandle<Exception> { tx ->
                tx.antall("oppdragsmottak.bevistabell") shouldBe 1L
                tx.antall("oppdragsmottak.akseptert") shouldBe 0L
                tx.antall("bestillingsprobe") shouldBe 0L
            }
        }

        test("aksept og bestilling lagres i samme transaksjon") {
            val bestillinger = mutableListOf<Pair<Personidentifikator, Year>>()
            var transaksjonsId: Long? = null
            val lagrer =
                DatabaseOppdragslagrer(
                    transaction = { block ->
                        transaction {
                            transaksjonsId = transaksjonsId()
                            block()
                        }
                    },
                    bestillSkattekort = { tx, fnr, aar ->
                        tx.transaksjonsId() shouldBe transaksjonsId
                        tx.antall("oppdragsmottak.akseptert") shouldBe 1L
                        tx.registrerBestilling(fnr, aar)
                        bestillinger.add(fnr to aar)
                    },
                )
            lagrer.lagreOppdrag(lagrer.lagreBevis(innsending), oppdrag)

            val fnr =
                oppdrag.oppdragstidslinje
                    .first()
                    .second.values
                    .first()
                    .gjelder
                    ?.opplysning
                    .shouldBeInstanceOf<Personidentifikator>()
            bestillinger shouldBe listOf(fnr to Year.of(2026))
            jdbi.useHandle<Exception> { tx ->
                tx.antall("oppdragsmottak.akseptert") shouldBe 1L
                tx.antall("bestillingsprobe") shouldBe 1L
            }
        }

        test("simulering og ugyldige oppdrag registreres som avvist uten bestilling") {
            val lagrer = DatabaseOppdragslagrer(transaction) { _, _, _ -> error("Skal ikke bestille skattekort") }
            val simulering =
                Oppdrag
                    .fraXml(xml.replace("<kodeAksjon>1</kodeAksjon>", "<kodeAksjon>3</kodeAksjon>"))
                    .shouldBeInstanceOf<Oppdrag.Simulering>()
            val ugyldig = Oppdrag.fraXml("<oppdrag>").shouldBeInstanceOf<Oppdrag.UgyldigOppdrag>()

            listOf(simulering, ugyldig).forEachIndexed { indeks, avvist ->
                lagrer.lagreOppdrag(lagrer.lagreBevis(innsending.copy(id = "avvist-$indeks")), avvist)
            }

            jdbi.useHandle<Exception> { tx ->
                tx.antall("oppdragsmottak.avvist") shouldBe 2L
                tx.antall("oppdragsmottak.akseptert") shouldBe 0L
            }
        }

        test("oppdrag aksepteres også når bestillingsfunksjonen ikke skriver noe") {
            val lagrer = DatabaseOppdragslagrer(transaction) { _, _, _ -> }
            lagrer.lagreOppdrag(lagrer.lagreBevis(innsending), oppdrag)

            jdbi.useHandle<Exception> { tx ->
                tx.antall("oppdragsmottak.akseptert") shouldBe 1L
                tx.antall("bestillingsprobe") shouldBe 0L
            }
        }

        test("bestillingsfunksjonen må konfigureres sammen med database") {
            val callback: (Handle, Personidentifikator, Year) -> Unit = { _, _, _ ->
                error("Skal ikke bestille under konfigurering")
            }
            val ubruktTransaksjon: (Handle.() -> Unit) -> Unit = { error("Skal ikke åpne transaksjon under konfigurering") }

            shouldThrow<IllegalArgumentException> { opprettOppdragslagrer(ubruktTransaksjon, null) }
            shouldThrow<IllegalArgumentException> { opprettOppdragslagrer(null, callback) }
            opprettOppdragslagrer(null, null) shouldBe NoopOppdragslagrer
            opprettOppdragslagrer(ubruktTransaksjon, callback).shouldBeInstanceOf<DatabaseOppdragslagrer>()
        }
    })
