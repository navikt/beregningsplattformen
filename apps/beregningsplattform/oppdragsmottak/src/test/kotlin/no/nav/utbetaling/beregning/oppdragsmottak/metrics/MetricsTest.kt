package no.nav.utbetaling.beregning.oppdragsmottak.metrics

import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.collections.map
import kotlin.collections.plus

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.Tag
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry

import no.nav.utbetaling.beregning.oppdrag.Oppdrag
import no.nav.utbetaling.beregning.oppdrag.Oppdragstidslinje
import no.nav.utbetaling.beregning.oppdragsmottak.intern.MetricsLytter
import no.nav.utbetaling.beregning.oppdragsmottak.intern.MetricsLytter.Companion.MOTTAK_METRICS_NAMESPACE

class MetricsTest :
    FunSpec({

        val registry = TestMeterRegistry()
        val lytter = MetricsLytter(registry)

        beforeEach {
            registry.resettCounters()
        }

        afterEach {
            registry.resettCounters()
        }

        listOf("utbetaling", "simulering", "ugyldig_oppdrag", "ugyldig_kombinasjon").forEach { type ->
            test("registrerer felt og tagger for $type") {
                val forekomst = forekomst()
                val metrikker = listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst)))
                val oppdrag =
                    when (type) {
                        "utbetaling" -> Oppdrag.Utbetaling(Oppdragstidslinje(), metrikker)
                        "simulering" -> Oppdrag.Simulering(Oppdragstidslinje(), metrikker)
                        "ugyldig_oppdrag" -> Oppdrag.UgyldigOppdrag(IllegalArgumentException("Ugyldige testdata"), metrikker)
                        else -> Oppdrag.UgyldigKombinasjon(IllegalArgumentException("Ugyldige testdata"), metrikker)
                    }

                lytter.nyttOppdrag("", oppdrag)

                registry.antallFelt() shouldBe 1.0
                registry.antall(forekomst, type) shouldBe 1.0
                registry.meters
                    .single()
                    .id.tags
                    .associate { it.key to it.value } shouldBe
                    (forekomst.tagsUtenFelt + ("oppdragstype" to type))
            }
        }

        test("registrerer vilkårlige feltnavn og tagger fra oppdraget") {
            val forekomster =
                listOf(
                    forekomst(felt = "et_felt", tags = mapOf("annen_tag" to "helt_annen_verdi")),
                    forekomst(felt = "et_annet_felt", tags = mapOf("annen_tag" to "annen_verdi")),
                )

            lytter.nyttOppdrag("", Oppdrag.Utbetaling(Oppdragstidslinje(), listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = forekomster))))

            registry.meters.size shouldBe 2
            forekomster.forEach { registry.antall(it) shouldBe 1.0 }
            forekomster.forEach { metrikk ->
                registry
                    .get("${MOTTAK_METRICS_NAMESPACE}_${metrikk.felt}")
                    .counter()
                    .id.tags
                    .associate { it.key to it.value } shouldBe (metrikk.tagsUtenFelt + ("oppdragstype" to "utbetaling"))
            }
        }

        test("teller hver forekomst av samme metrikk") {
            val forekomst = forekomst()

            lytter.nyttOppdrag("", Oppdrag.Utbetaling(Oppdragstidslinje(), listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst, forekomst)))))

            registry.antallFelt() shouldBe 2.0
            registry.antall(forekomst) shouldBe 2.0
        }

        test("skiller tellere med samme felt og ulike taggverdier") {
            val forekomster =
                listOf(
                    forekomst(),
                    forekomst(tags = mapOf("testtag" to "annen_verdi")),
                )

            lytter.nyttOppdrag("", Oppdrag.Utbetaling(Oppdragstidslinje(), listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = forekomster))))

            registry.meters.size shouldBe 2
            forekomster.forEach { registry.antall(it) shouldBe 1.0 }
        }

        test("teller på nytt ved gjentatt behandling av samme oppdrag") {
            val forekomst = forekomst()
            val oppdrag = Oppdrag.Utbetaling(Oppdragstidslinje(), listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst, forekomst))))

            repeat(2) { lytter.nyttOppdrag("", oppdrag) }

            registry.antallFelt() shouldBe 4.0
            registry.antall(forekomst) shouldBe 4.0
        }

        test("skiller tellere etter oppdragstype") {
            val forekomst = forekomst()

            lytter.nyttOppdrag("", Oppdrag.Utbetaling(Oppdragstidslinje(), listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst)))))
            lytter.nyttOppdrag("", Oppdrag.Simulering(Oppdragstidslinje(), listOf(Oppdrag.Metrikk("innsendte_felt", forekomster = listOf(forekomst)))))

            registry.antallFelt() shouldBe 2.0
            registry.antall(forekomst, "utbetaling") shouldBe 1.0
            registry.antall(forekomst, "simulering") shouldBe 1.0
        }

        test("registrerer ingen tellere for et oppdrag uten metrikker") {
            lytter.nyttOppdrag("", Oppdrag.Utbetaling(Oppdragstidslinje(), emptyList()))

            registry.antallFelt() shouldBe 0.0
        }
    })

private fun forekomst(
    felt: String = "testfelt",
    tags: Map<String, String> = mapOf("testtag" to "testverdi"),
) = Oppdrag.Metrikk.Forekomst(tags + ("felt" to felt))

private val Oppdrag.Metrikk.Forekomst.felt get() = tags.getValue("felt")
private val Oppdrag.Metrikk.Forekomst.tagsUtenFelt get() = tags.minus("felt")

private class TestMeterRegistry : PrometheusMeterRegistry(PrometheusConfig.DEFAULT) {
    override fun getMeters() = super.meters.filter { it.id.name.startsWith("beregningsplattformen") }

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

    fun antall(
        forekomst: Oppdrag.Metrikk.Forekomst,
        type: String = "utbetaling",
    ) = get("${MOTTAK_METRICS_NAMESPACE}_${forekomst.felt}")
        .tags((forekomst.tagsUtenFelt + ("oppdragstype" to type)).map { (navn, verdi) -> Tag.of(navn, verdi) })
        .counter()
        .count()
}
