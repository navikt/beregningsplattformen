package no.nav.utbetaling.beregning.oppdragsmottak.intern

import java.time.Instant

import kotlinx.coroutines.delay

import com.zaxxer.hikari.HikariDataSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import libs.jdbc.JdbiTransactions
import libs.jdbc.Transactions
import libs.mq.FakeMQ
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.Oppdrag
import libs.oppdrag.OppdragId
import org.flywaydb.core.Flyway
import org.testcontainers.containers.PostgreSQLContainer

class OppdragsmottakRepositoryTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        var dataSource: HikariDataSource? = null
        lateinit var transactions: JdbiTransactions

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
            transactions = JdbiTransactions(database)
        }

        afterSpec {
            try {
                dataSource?.close()
            } finally {
                postgres.stop()
            }
        }

        beforeEach {
            transactions.transaction {
                Transactions.currentTransaction().execute(
                    "TRUNCATE TABLE oppdragsmottak.avvist, oppdragsmottak.akseptert, oppdragsmottak.bevistabell",
                )
            }
        }

        test("lagrer og henter et akseptert oppdrag fra NyttOppdragDP.xml") {
            val payload =
                checkNotNull(OppdragsmottakRepositoryTest::class.java.getResource("/NyttOppdragDP.xml"))
                    .readText()
            val oppdrag = Oppdrag.fraXml(payload).shouldBeInstanceOf<Oppdrag.Utbetaling>()
            val oppdragsversjon =
                oppdrag.oppdragstidslinje
                    .first()
                    .second.values
                    .first()

            transactions.transaction {
                val bevisId = OppdragsmottakRepository.lagreBevis(Innsending(payload, "tøysete-id", Instant.now()))
                OppdragsmottakRepository.lagreAkseptert(oppdragsversjon.fagområde, oppdragsversjon.fagsystemId, bevisId)
                val beregningstidspunkt = Instant.now()

                OppdragsmottakRepository.finnOppdrag(
                    setOf(OppdragId(oppdragsversjon.fagområde, oppdragsversjon.fagsystemId)),
                    beregningstidspunkt,
                ) shouldBe listOf(payload)
            }
        }

        test("finner aksepterte oppdrag for riktig fagsystem og fagområde til og med beregningstidspunktet") {
            val tidspunkt = Instant.parse("2026-01-15T12:00:00Z")
            val fagområde = Fagområde("AAP")
            val fagsystemId = FagsystemId("testoppdrag")

            transactions.transaction {
                suspend fun lagre(
                    payload: String,
                    eksternt: Instant = tidspunkt,
                    fag: Fagområde = fagområde,
                    id: FagsystemId = fagsystemId,
                ) {
                    val bevisId = OppdragsmottakRepository.lagreBevis(Innsending(payload, null, eksternt))
                    OppdragsmottakRepository.lagreAkseptert(fag, id, bevisId)
                }

                lagre("<oppdrag>tidligere</oppdrag>", eksternt = tidspunkt.minusSeconds(1))
                lagre("<oppdrag>samme tidspunkt</oppdrag>")
                lagre("<oppdrag>senere</oppdrag>", eksternt = tidspunkt.plusSeconds(1))
                lagre("<oppdrag>annet fagområde</oppdrag>", fag = Fagområde("PEN"))
                lagre("<oppdrag>annet fagsystem</oppdrag>", id = FagsystemId("annet-testoppdrag"))

                OppdragsmottakRepository.finnOppdrag(setOf(OppdragId(fagområde, fagsystemId)), tidspunkt) shouldContainExactlyInAnyOrder
                    listOf("<oppdrag>tidligere</oppdrag>", "<oppdrag>samme tidspunkt</oppdrag>")
            }
        }

        test("finner flere oppdrags-ID-er uten å blande fagområde og fagsystem-ID") {
            val tidspunkt = Instant.parse("2026-01-15T12:00:00Z")
            val første = OppdragId(Fagområde("AAP"), FagsystemId("første-oppdrag"))
            val andre = OppdragId(Fagområde("PEN"), FagsystemId("andre-oppdrag"))

            transactions.transaction {
                suspend fun lagre(
                    payload: String,
                    id: OppdragId,
                    eksternt: Instant = tidspunkt,
                ) {
                    val bevisId = OppdragsmottakRepository.lagreBevis(Innsending(payload, null, eksternt))
                    OppdragsmottakRepository.lagreAkseptert(id.fagområde, id.fagsystemId, bevisId)
                }

                lagre("<oppdrag>første</oppdrag>", første, tidspunkt.minusSeconds(1))
                lagre("<oppdrag>andre</oppdrag>", andre)
                lagre("<oppdrag>første senere</oppdrag>", første, tidspunkt.plusSeconds(1))
                lagre("<oppdrag>andre senere</oppdrag>", andre, tidspunkt.plusSeconds(1))
                lagre("<oppdrag>første krysskombinasjon</oppdrag>", OppdragId(første.fagområde, andre.fagsystemId))
                lagre("<oppdrag>andre krysskombinasjon</oppdrag>", OppdragId(andre.fagområde, første.fagsystemId))
                OppdragsmottakRepository.lagreBevis(Innsending("<oppdrag>ikke akseptert</oppdrag>", null, tidspunkt))

                OppdragsmottakRepository.finnOppdrag(setOf(første, andre), tidspunkt) shouldContainExactlyInAnyOrder
                    listOf("<oppdrag>første</oppdrag>", "<oppdrag>andre</oppdrag>")
            }
        }

        test("returnerer tom liste når ingen oppdrags-ID-er finnes") {
            transactions.transaction {
                OppdragsmottakRepository.finnOppdrag(
                    setOf(OppdragId(Fagområde("AAP"), FagsystemId("ukjent"))),
                    Instant.now(),
                ) shouldBe emptyList()
            }
        }

        test("returnerer tom liste for et tomt sett med oppdrags-ID-er") {
            transactions.transaction {
                val tidspunkt = Instant.parse("2026-01-15T12:00:00Z")
                val bevisId = OppdragsmottakRepository.lagreBevis(Innsending("<oppdrag/>", null, tidspunkt))
                OppdragsmottakRepository.lagreAkseptert(Fagområde("AAP"), FagsystemId("testoppdrag"), bevisId)

                OppdragsmottakRepository.finnOppdrag(emptySet(), tidspunkt) shouldBe emptyList()
            }
        }

        test("lagrer avvisning knyttet til beviset") {
            transactions.transaction {
                val bevisId = OppdragsmottakRepository.lagreBevis(Innsending("<ugyldig/>", null, Instant.now()))

                OppdragsmottakRepository.lagreFeil("Ugyldig oppdrag", bevisId)

                Transactions.currentTransaction()
                    .createQuery("SELECT feilmelding FROM oppdragsmottak.avvist WHERE bevistabell_id = :id")
                    .bind("id", bevisId)
                    .mapTo(String::class.java)
                    .one() shouldBe "Ugyldig oppdrag"
            }
        }

        test("repository krever en aktiv transaksjon") {
            shouldThrow<IllegalStateException> {
                OppdragsmottakRepository.lagreBevis(Innsending("<oppdrag/>", null, Instant.now()))
            }
            shouldThrow<IllegalStateException> {
                OppdragsmottakRepository.lagreFeil("Ugyldig oppdrag", 1)
            }
            shouldThrow<IllegalStateException> {
                OppdragsmottakRepository.lagreAkseptert(Fagområde("AAP"), FagsystemId("testoppdrag"), 1)
            }
            shouldThrow<IllegalStateException> {
                OppdragsmottakRepository.finnOppdrag(emptySet(), Instant.now())
            }
        }

        test("ruller tilbake både bevis og aksept ved feil og bevarer den opprinnelige feilen") {
            val feil = IllegalArgumentException("Behandlingen feilet")
            val id = OppdragId(Fagområde("AAP"), FagsystemId("testoppdrag"))

            shouldThrow<IllegalArgumentException> {
                transactions.transaction {
                    val bevisId = OppdragsmottakRepository.lagreBevis(Innsending("<oppdrag/>", null, Instant.now()))
                    OppdragsmottakRepository.lagreAkseptert(id.fagområde, id.fagsystemId, bevisId)
                    throw feil
                }
            } shouldBe feil

            transactions.transaction {
                OppdragsmottakRepository.finnOppdrag(setOf(id), Instant.now()) shouldBe emptyList()
                Transactions
                    .currentTransaction()
                    .createQuery("SELECT count(*) FROM oppdragsmottak.bevistabell")
                    .mapTo(Long::class.java)
                    .one() shouldBe 0L
            }
        }

        test("databaselytteren fullfører transaksjonen før neste lytter feiler") {
            val payload = checkNotNull(javaClass.getResource("/NyttOppdragDP.xml")).readText()
            val oppdrag = Oppdrag.fraXml(payload).shouldBeInstanceOf<Oppdrag.Utbetaling>()
            val oppdragsversjon = oppdrag.oppdragstidslinje.first().second.values.first()
            val mq = FakeMQ()
            val consumer =
                OppdragXmlConsumer(
                    testConfig,
                    listOf(
                        DatabaseLytter(transactions),
                        InternOppdragslytter { _, _ ->
                            delay(1)
                            error("Neste lytter feilet")
                        },
                    ),
                    mqFactory = { mq },
                )

            consumer.use { mq.motta(payload) }

            mq.sendteMeldinger() shouldBe listOf("OPPDRAG_BOQ" to payload)
            transactions.transaction {
                OppdragsmottakRepository.finnOppdrag(
                    setOf(OppdragId(oppdragsversjon.fagområde, oppdragsversjon.fagsystemId)),
                    Instant.now(),
                ) shouldBe listOf(payload)
            }
        }

        test("databaselytteren lagrer avviste oppdrag før meldingen sendes til BOQ") {
            val payload = "<oppdrag>"
            val mq = FakeMQ()
            val consumer =
                OppdragXmlConsumer(
                    testConfig,
                    listOf(DatabaseLytter(transactions)),
                    mqFactory = { mq },
                )

            consumer.use { mq.motta(payload) }

            mq.sendteMeldinger() shouldBe listOf("OPPDRAG_BOQ" to payload)
            transactions.transaction {
                Transactions
                    .currentTransaction()
                    .createQuery(
                        "SELECT payload FROM oppdragsmottak.bevistabell b JOIN oppdragsmottak.avvist a ON b.id = a.bevistabell_id",
                    ).mapTo(String::class.java)
                    .list() shouldBe listOf(payload)
            }
        }
    })
