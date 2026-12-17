package apps.trekk

import javax.sql.DataSource

import apps.trekk.jobb.BehandleTrekkmeldingJobb
import io.micrometer.core.instrument.Gauge
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import io.prometheus.metrics.core.metrics.Counter

private const val NAMESPACE = "beregningsplattform_trekk"

object Metrics {
    val prometheusMeterRegistry =
        PrometheusMeterRegistry(PrometheusConfig.DEFAULT)

    val trekkOkCounter: Counter =
        Counter
            .builder()
            .name("${NAMESPACE}_trekk_mq_listener")
            .help("Antall mottatte trekk fra OS Z")
            .withoutExemplars()
            .register(prometheusMeterRegistry.prometheusRegistry)

    val trekkFeiletCounter: Counter =
        Counter
            .builder()
            .name("${NAMESPACE}_trekk_mq_listener_boq")
            .help("Antall mottatte trekk fra OS Z som feiler og sendes til BOQ")
            .withoutExemplars()
            .register(prometheusMeterRegistry.prometheusRegistry)

    internal fun registrerJobbmetrikker(dataSource: DataSource) {
        Gauge
            .builder("${NAMESPACE}_trekk_jobber_oppbrukt_forsoksgrense", TransactionProvider(dataSource)) { transaksjoner ->
                runCatching {
                    transaksjoner.transaction(readOnly = true) { handle ->
                        handle
                            .createQuery(
                                """
                                SELECT COUNT(*) FROM jobb
                                WHERE type = :type AND status = 'FEILET' AND antall_forsok >= :maksForsok
                                """.trimIndent(),
                            ).bind("type", BehandleTrekkmeldingJobb.TYPE)
                            .bind("maksForsok", BehandleTrekkmeldingJobb.MAKS_FORSØK)
                            .mapTo(Long::class.javaObjectType)
                            .one()
                            .toDouble()
                    }
                }.getOrDefault(Double.NaN)
            }.description("Antall trekkjobber som har brukt opp alle forsøk")
            .strongReference(true)
            .register(prometheusMeterRegistry)
    }
}
