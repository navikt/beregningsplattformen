package apps.trekk

import apps.trekk.domain.TrekkFagomraade
import apps.trekk.domain.Trekkperiode
import apps.trekk.domain.Trekkvedtak
import apps.trekk.dto.Fagomraade
import apps.trekk.dto.Periode
import apps.trekk.dto.Trekk

class TrekkvedtakEndringsplanlegger {
    fun planlegg(
        mottatteTrekk: Trekk,
        eksisterendeTrekk: Trekkvedtak? = null,
    ): TrekkvedtakEndringsplan {
        val eksisterendePerioder = eksisterendeTrekk?.trekkperioder.orEmpty()
        val mottattePerioder = mottatteTrekk.perioder.periode.filter { it.feilRegPeriode != "J" }
        val mottatteFagomraader = mottatteTrekk.fagomraader.fagomraade.filter { it.feilRegFagomraade != "J" }
        val eksisterendePeriodenoekler = eksisterendePerioder.map { it.datoFom }.toSet()
        val mottattePeriodenoekler = mottattePerioder.map { it.periodeFomDato }.toSet()
        val (oppdatertePerioder, nyePerioder) =
            mottattePerioder
                .partition { it.periodeFomDato in eksisterendePeriodenoekler }

        val eksisterendeFagomraader = eksisterendeTrekk?.fagomraader.orEmpty()
        val eksisterendeFagomraadekoder = eksisterendeFagomraader.map { it.fagomraadeKode }.toSet()
        val mottatteFagomraadekoder = mottatteFagomraader.map { it.kodeFagomraade }.toSet()
        val (oppdaterteFagomraader, nyeFagomraader) =
            mottatteFagomraader
                .partition { it.kodeFagomraade in eksisterendeFagomraadekoder }
        return TrekkvedtakEndringsplan(
            nyePerioder = nyePerioder,
            oppdatertePerioder = oppdatertePerioder,
            fjernedePerioder = eksisterendePerioder.filter { it.datoFom !in mottattePeriodenoekler },
            nyeFagomraader = nyeFagomraader,
            oppdaterteFagomraader = oppdaterteFagomraader,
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
