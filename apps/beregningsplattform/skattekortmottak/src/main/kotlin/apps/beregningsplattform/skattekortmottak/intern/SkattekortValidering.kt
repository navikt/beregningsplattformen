package apps.beregningsplattform.skattekortmottak.intern

internal fun validerPersonidentOgAar(
    personident: String,
    inntektsaar: Int,
) {
    require(personident.length == 11 && personident.all { it in '0'..'9' }) { "Personident må bestå av 11 sifre" }
    require(inntektsaar in 1900..9999) { "Ugyldig inntektsår" }
}
