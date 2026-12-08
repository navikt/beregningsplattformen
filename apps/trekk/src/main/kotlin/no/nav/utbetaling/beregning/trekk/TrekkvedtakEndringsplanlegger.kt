package no.nav.utbetaling.beregning.trekk

import no.nav.utbetaling.beregning.trekk.domain.TrekkFagomraade
import no.nav.utbetaling.beregning.trekk.domain.Trekkperiode
import no.nav.utbetaling.beregning.trekk.domain.Trekkvedtak
import no.nav.utbetaling.beregning.trekk.dto.Fagomraade
import no.nav.utbetaling.beregning.trekk.dto.Periode
import no.nav.utbetaling.beregning.trekk.dto.Trekk

class TrekkvedtakEndringsplanlegger {
    fun planlegg(
        mottatteTrekk: Trekk,
        eksisterendeTrekk: Trekkvedtak? = null,
    ): TrekkvedtakEndringsplan {
        val eksisterendePerioder = eksisterendeTrekk?.trekkperioder.orEmpty()
        val mottattePerioder = mottatteTrekk.perioder.periode
        val mottatteFagomraader = mottatteTrekk.fagomraader.fagomraade
        val eksisterendePeriodenoekler = eksisterendePerioder.map { it.datoFom }.toSet()
        val mottattePeriodenoekler =
            mottattePerioder
                .filter { it.feilRegPeriode != "J" }
                .map { it.periodeFomDato }
                .toSet()
        val (oppdatertePerioder, nyePerioder) =
            mottattePerioder
                .partition { it.periodeFomDato in eksisterendePeriodenoekler }

        val eksisterendeFagomraader = eksisterendeTrekk?.fagomraader.orEmpty()
        val eksisterendeFagomraadekoder = eksisterendeFagomraader.map { it.fagomraadeKode }.toSet()
        val mottatteFagomraadekoder =
            mottatteFagomraader
                .filter { it.feilRegFagomraade != "J" }
                .map { it.kodeFagomraade }
                .toSet()
        val (oppdaterteFagomraader, nyeFagomraader) =
            mottatteFagomraader
                .partition { it.kodeFagomraade in eksisterendeFagomraadekoder }
        return TrekkvedtakEndringsplan(
            nyePerioder = nyePerioder.filter { it.feilRegPeriode != "J" },
            oppdatertePerioder = oppdatertePerioder.filter { it.feilRegPeriode != "J" },
            fjernedePerioder = eksisterendePerioder.filter { it.datoFom !in mottattePeriodenoekler },
            nyeFagomraader = nyeFagomraader.filter { it.feilRegFagomraade != "J" },
            oppdaterteFagomraader = oppdaterteFagomraader.filter { it.feilRegFagomraade != "J" },
            fjernedeFagomraader = eksisterendeFagomraader.filter { it.fagomraadeKode !in mottatteFagomraadekoder },
        )
    }
}

data class TrekkvedtakEndringsplan(
    val nyePerioder: List<Periode>,
    val oppdatertePerioder: List<Periode>,
    val fjernedePerioder: List<Trekkperiode>,
    val nyeFagomraader: List<Fagomraade>,
    val oppdaterteFagomraader: List<Fagomraade>,
    val fjernedeFagomraader: List<TrekkFagomraade>,
)
