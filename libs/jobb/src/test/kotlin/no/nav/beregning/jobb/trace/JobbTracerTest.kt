package no.nav.beregning.jobb.trace

import java.time.LocalDateTime

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

import no.nav.beregning.jobb.Jobbrad
import no.nav.beregning.jobb.Jobbstatus

class JobbTracerTest :
    FunSpec({
        val record =
            Jobbrad(
                id = 1,
                type = "test",
                status = Jobbstatus.PLUKKET,
                payload = "x",
                prioritet = 30,
                antallForsok = 0,
                nesteKjoring = LocalDateTime.now(),
                parameters = null,
            )

        test("span kjører blokken og returnerer verdien, også uten OTel-agent (no-op)") {
            val resultat = JobbTracer.span(record) { 123 }
            resultat shouldBe 123
        }

        test("span propagerer exceptions") {
            try {
                JobbTracer.span(record) { throw IllegalStateException("boom") }
                throw AssertionError("skulle kastet")
            } catch (e: IllegalStateException) {
                e.message shouldBe "boom"
            }
        }
    })
