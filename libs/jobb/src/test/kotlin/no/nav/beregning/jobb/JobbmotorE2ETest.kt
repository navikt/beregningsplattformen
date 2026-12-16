package no.nav.beregning.jobb

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Ende-til-ende: en ekte Jobbtype registreres, enqueues, og vi verifiserer at Jobbmotor plukker
 * den opp og kjører utfor(). Latch gjør ventingen deterministisk, ingen vilkårlig sleep.
 */
class JobbmotorE2ETest :
    FunSpec({
        test("en registrert Jobbtype blir plukket opp og kjørt") {
            val ds = TestDatabase.nyDataSource()
            val jdbi = TestDatabase.jdbi(ds)

            val latch = CountDownLatch(1)
            val mottattPayload = AtomicReference<String>()

            val minJobbtype =
                object : Jobbtype {
                    override val type = "min-test-jobb"
                    override val navn = "Min testjobb"
                    override val beskrivelse = "Setter payload og teller ned latchen"

                    override fun konstruer(): Jobb =
                        Jobb { input, transaksjon ->
                            transaksjon.isInTransaction() shouldBe true
                            mottattPayload.set(input.payload)
                            latch.countDown()
                        }
                }

            val runner =
                Jobbmotor(
                    dataSource = ds,
                    registry = Jobbregister(listOf(minJobbtype)),
                    antallWorkere = 2,
                    pollInterval = Duration.ofMillis(50),
                    tomKoBackoff = Duration.ofMillis(50),
                )

            try {
                jdbi.useTransaction<Exception> {
                    JobbRepository(it).leggTil(Jobbinput(type = "min-test-jobb", payload = "hei"))
                }
                runner.start()

                latch.await(10, TimeUnit.SECONDS) shouldBe true
                mottattPayload.get() shouldBe "hei"
            } finally {
                runner.stop(Duration.ofSeconds(5))
            }

            // Jobben skal være markert FERDIG etter vellykket kjøring
            val status =
                jdbi.withHandle<String, Exception> {
                    it
                        .createQuery("SELECT status FROM JOBB WHERE type = 'min-test-jobb'")
                        .mapTo(String::class.java)
                        .one()
                }
            status shouldBe "FERDIG"
        }
    })
