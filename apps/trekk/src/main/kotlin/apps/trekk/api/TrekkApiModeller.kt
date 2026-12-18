package apps.trekk.api

import java.math.BigDecimal
import java.time.LocalDate

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

import libs.kotlinx.LocalDateJson

@Serializable
data class TrekkOppslagRequest(
    val fodselsnummer: String,
    val fom: LocalDateJson? = null, // når fom=null finner vi alle periodene for trekkene til personen, ellers finner vi kun trekkene som har gyldige perioder som omfatter fom-datoen.
)

@Serializable
data class TrekkVedtakResponse(
    val id: Long,
    val eksternTrekkId: Long,
    // TODO: Suppler med trekktypebeskrivelse når metadata er tilgjengelig.
    val trekktypeKode: String,
    @Contextual
    val belopSaldo: BigDecimal?,
    @Contextual
    val gyldigTom: LocalDate?,
    // TODO: Suppler med prioritetsmetadata når dette er tilgjengelig.
    @Contextual
    val datoPriFom: LocalDate?,
    val trekkperioder: List<TrekkperiodeResponse>,
    val fagomraader: List<TrekkFagomraadeResponse>,
)

@Serializable
data class TrekkperiodeResponse(
    @Contextual
    val datoFom: LocalDate,
    @Contextual
    val datoTom: LocalDate?,
    @Contextual
    val sats: BigDecimal,
    val satstype: String,
)

@Serializable
data class TrekkFagomraadeResponse(
    val kode: String,
)
