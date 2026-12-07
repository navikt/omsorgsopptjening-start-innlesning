package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository

import no.nav.pensjon.opptjening.omsorgsopptjening.felles.serializeList
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.endringshistorikk.HistorikkInnslag

internal fun HistorikkInnslag.tilJsonArrayString(): String = listOf(this).serializeList()
