package libs.beregning.oppdrag25

import java.time.LocalDate

data class Skyldner153(
    val skyldnerId: String,
    val datoSkyldnerFom: LocalDate,
    val tidspktReg: String,
    val saksbehId: String,
)
