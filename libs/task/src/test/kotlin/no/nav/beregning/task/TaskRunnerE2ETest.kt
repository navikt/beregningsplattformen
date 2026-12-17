package no.nav.beregning.task

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

import kotlin.time.Duration.Companion.seconds

import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

import no.nav.beregning.task.cron.CronExpression

/**
 * Ende-til-ende: en TaskType registreres, enqueues, og vi verifiserer at TaskRunner plukker
 * den opp og kjører utfor(). Latch gjør ventingen deterministisk, ingen vilkårlig sleep.
 */
class TaskRunnerE2ETest :
    FunSpec({
        test("periodisk jobb fortsetter etter siste mislykkede forsøk uten å holde en databasetilkobling") {
            val ds = TestDatabase.nyDataSource()
            val jdbi = TestDatabase.jdbi(ds)
            val aktiveTilkoblinger = AtomicInteger(-1)
            val type =
                object : TaskType {
                    override val type = "periodisk-test"
                    override val navn = type
                    override val beskrivelse = type
                    override val retries = 1
                    override val cron = CronExpression.create("0 */10 * * * *")
                    override val utforUtenTransaksjon = true

                    override fun konstruer() =
                        Task {
                            aktiveTilkoblinger.set(ds.hikariPoolMXBean.activeConnections)
                            throw IllegalStateException("Planlagt feil")
                        }
                }
            val input = TaskInput(type.type, "", unikNoekkel = type.type)
            jdbi.useTransaction<Exception> {
                val repo = TaskRepository(it)
                (repo.leggTilHvisIngenAktiv(input) != null) shouldBe true
                repo.leggTilHvisIngenAktiv(input) shouldBe null
            }
            TaskRunner(ds, TaskRegistry(listOf(type)), antallWorkere = 1, tomKoBackoff = Duration.ofMillis(20)).use { runner ->
                runner.start()
                eventually(5.seconds) {
                    jdbi.withHandle<List<String>, Exception> { handle ->
                        handle.createQuery("SELECT status FROM JOBB ORDER BY id").mapTo(String::class.java).list()
                    } shouldBe listOf("FEILET", "KLAR")
                }
                aktiveTilkoblinger.get() shouldBe 0
            }
            ds.close()
        }

        test("en registrert TaskType blir plukket opp og kjørt") {
            val ds = TestDatabase.nyDataSource()
            val jdbi = TestDatabase.jdbi(ds)

            val latch = CountDownLatch(1)
            val mottattPayload = AtomicReference<String>()

            val minTaskType =
                object : TaskType {
                    override val type = "min-test-task"
                    override val navn = "Min testtask"
                    override val beskrivelse = "Setter payload og teller ned latchen"

                    override fun konstruer(): Task =
                        Task { input ->
                            mottattPayload.set(input.payload)
                            latch.countDown()
                        }
                }

            val runner =
                TaskRunner(
                    dataSource = ds,
                    registry = TaskRegistry(listOf(minTaskType)),
                    antallWorkere = 2,
                    pollInterval = Duration.ofMillis(50),
                    tomKoBackoff = Duration.ofMillis(50),
                )

            try {
                jdbi.useTransaction<Exception> {
                    TaskRepository(it).leggTil(TaskInput(type = "min-test-task", payload = "hei"))
                }
                runner.start()

                latch.await(10, TimeUnit.SECONDS) shouldBe true
                mottattPayload.get() shouldBe "hei"
            } finally {
                runner.stop(Duration.ofSeconds(5))
            }

            // Tasken skal være markert FERDIG etter vellykket kjøring
            val status =
                jdbi.withHandle<String, Exception> {
                    it
                        .createQuery("SELECT status FROM JOBB WHERE type = 'min-test-task'")
                        .mapTo(String::class.java)
                        .one()
                }
            status shouldBe "FERDIG"
        }
    })
