package no.nav.utbetaling.beregning.trekk.config

import io.ktor.server.plugins.requestvalidation.RequestValidationConfig
import io.ktor.server.plugins.requestvalidation.ValidationResult

import no.nav.utbetaling.beregning.trekk.api.TrekkOppslagRequest

internal fun RequestValidationConfig.requestValidationTrekkConfig() {
    validate<TrekkOppslagRequest> { request ->
        if (request.fodselsnummer.length == 11 && request.fodselsnummer.all { it in '0'..'9' }) {
            ValidationResult.Valid
        } else {
            ValidationResult.Invalid("Fødselsnummer må bestå av 11 sifre")
        }
    }
}
