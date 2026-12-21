package apps.beregningsplattform.oppdragsmottak.metrics

import java.time.Instant

import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.collections.map
import kotlin.collections.plus

import apps.beregningsplattform.oppdragsmottak.intern.Bevis
import apps.beregningsplattform.oppdragsmottak.intern.MetricsLytter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.Tag
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import libs.beregningcontext.BeregningContext
import libs.beregningcontext.Outbox
import libs.domene.identifikator.Personidentifikator
import libs.oppdrag.Fagområde
import libs.oppdrag.FagsystemId
import libs.oppdrag.Innsending
import libs.oppdrag.Oppdrag
import libs.oppdrag.OppdragId
import libs.oppdrag.Oppdragstidslinje

class MetricsTest :
    FunSpec({

        val registry = TestMeterRegistry()
        val lytter = MetricsLytter(registry)
        val bevis = Bevis(xml = "", id = "ID:test", tidspunkt = Instant.EPOCH)

        beforeEach {
            registry.resettCounters()
        }

        afterEach {
            registry.resettCounters()
        }

        listOf("utbetaling", "simulering", "ugyldig_oppdrag").forEach { type ->
            test("registrerer felt og tagger for $type") {
                val forekomst = forekomst()
                val metrikker = listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst)))
                val innsending =
                    when (type) {
                        "utbetaling" -> utbetaling(metrikker)
                        "simulering" -> simulering(metrikker)
                        else -> Innsending.UgyldigInnsending(IllegalArgumentException("Ugyldige testdata"), metrikker)
                    }

                lytter.nyttOppdrag(context, bevis, innsending)

                registry.antallFelt() shouldBe 1.0
                registry.antall(forekomst, type) shouldBe 1.0
                registry.meters
                    .single()
                    .id.tags
                    .associate { it.key to it.value } shouldBe
                    (forekomst.tags + ("oppdragstype" to type) + ("modul" to "oppdragsmottak"))
            }
        }

        test("registrerer vilkårlige feltnavn og tagger fra oppdraget") {
            val forekomster =
                listOf(
                    forekomst(felt = "et_felt", tags = mapOf("annen_tag" to "helt_annen_verdi", "tom_tag" to "")),
                    forekomst(felt = "et_annet_felt", tags = mapOf("annen_tag" to "annen_verdi", "tom_tag" to "ikke_tom")),
                )

            lytter.nyttOppdrag(context, bevis, utbetaling(listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = forekomster))))

            registry.meters.size shouldBe 2
            forekomster.forEach { registry.antall(it) shouldBe 1.0 }
            forekomster.forEach { metrikk ->
                registry
                    .get("innsendte_felt")
                    .tags((metrikk.tags + ("oppdragstype" to "utbetaling") + ("modul" to "oppdragsmottak")).map { (navn, verdi) -> Tag.of(navn, verdi) })
                    .counter()
                    .id.tags
                    .associate { it.key to it.value } shouldBe
                    (metrikk.tags + ("oppdragstype" to "utbetaling") + ("modul" to "oppdragsmottak"))
            }
        }

        test("registrerer ikke legacy-tellere") {
            val forekomst = forekomst()

            lytter.nyttOppdrag(context, bevis, utbetaling(listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst)))))

            registry.antall(forekomst) shouldBe 1.0
            registry.harLegacyTellere() shouldBe false
        }

        test("teller hver forekomst av samme metrikk") {
            val forekomst = forekomst()

            lytter.nyttOppdrag(context, bevis, utbetaling(listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst, forekomst)))))

            registry.antallFelt() shouldBe 2.0
            registry.antall(forekomst) shouldBe 2.0
        }

        test("skiller tellere med samme felt og ulike taggverdier") {
            val forekomster =
                listOf(
                    forekomst(),
                    forekomst(tags = mapOf("testtag" to "annen_verdi")),
                )

            lytter.nyttOppdrag(context, bevis, utbetaling(listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = forekomster))))

            registry.meters.size shouldBe 2
            forekomster.forEach { registry.antall(it) shouldBe 1.0 }
        }

        test("teller på nytt ved gjentatt behandling av samme oppdrag") {
            val forekomst = forekomst()
            val innsending = utbetaling(listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst, forekomst))))

            repeat(2) { lytter.nyttOppdrag(context, bevis, innsending) }

            registry.antallFelt() shouldBe 4.0
            registry.antall(forekomst) shouldBe 4.0
        }

        test("skiller tellere etter oppdragstype") {
            val forekomst = forekomst()

            lytter.nyttOppdrag(context, bevis, utbetaling(listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst)))))
            lytter.nyttOppdrag(context, bevis, simulering(listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst)))))

            registry.antallFelt() shouldBe 2.0
            registry.antall(forekomst, "utbetaling") shouldBe 1.0
            registry.antall(forekomst, "simulering") shouldBe 1.0
        }

        test("registrerer ingen tellere for et oppdrag uten metrikker") {
            lytter.nyttOppdrag(context, bevis, utbetaling(emptyList()))

            registry.antallFelt() shouldBe 0.0
        }
    })

private val context =
    object : BeregningContext {
        override val outbox = Outbox()
        override val handle = null

        override fun <R> invoke(block: BeregningContext.() -> R) = block()
    }

private val oppdragId = OppdragId(Fagområde("TEST"), FagsystemId("1"))

private fun utbetaling(metrikker: List<Oppdrag.Metrikk>) = Innsending.Utbetaling(Personidentifikator("11111111111"), oppdragId, Oppdragstidslinje(), metrikker)

private fun simulering(metrikker: List<Oppdrag.Metrikk>) = Innsending.Simulering(Personidentifikator("11111111111"), oppdragId, Oppdragstidslinje(), metrikker)

private fun forekomst(
    felt: String = "testfelt",
    tags: Map<String, String> = mapOf("testtag" to "testverdi"),
) = Oppdrag.Metrikk.Forekomst(tags + ("felt" to felt))

private class TestMeterRegistry : PrometheusMeterRegistry(PrometheusConfig.DEFAULT) {
    override fun getMeters() = super.meters.filter { it.id.name == "innsendte_felt" }

    fun resettCounters() {
        meters.forEach { remove(it) }
    }

    fun antallFelt() =
        meters.sumOf {
            get(it.id.name)
                .tags(it.id.tags)
                .counter()
                .count()
        }

    fun harLegacyTellere() = super.meters.any { it.id.name.startsWith("beregningsplattformen_beregningsplattform_mottak_") }

    fun antall(
        forekomst: Oppdrag.Metrikk.Forekomst,
        type: String = "utbetaling",
    ) = get("innsendte_felt")
        .tags((forekomst.tags + ("oppdragstype" to type) + ("modul" to "oppdragsmottak")).map { (navn, verdi) -> Tag.of(navn, verdi) })
        .counter()
        .count()
}
