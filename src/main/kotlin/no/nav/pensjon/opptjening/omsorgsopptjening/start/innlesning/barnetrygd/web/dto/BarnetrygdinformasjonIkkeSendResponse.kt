package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.web.dto

import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.Feilinformasjon
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdinformasjon
import java.time.Instant
import java.util.UUID

data class BarnetrygdinformasjonIkkeSendResponse(
    val barnetrygdinformasjonId: UUID,
    val barnetrygdmottakerId: UUID,
    val created: Instant,
    val opptjeningsAr: Int,
    val status: String,
    val feiltypeKlasse: String?,
    val exceptionType: String?,
) {
    companion object {
        fun from(informasjon: Barnetrygdinformasjon): BarnetrygdinformasjonIkkeSendResponse {
            return BarnetrygdinformasjonIkkeSendResponse(
                barnetrygdinformasjonId = informasjon.id,
                barnetrygdmottakerId = informasjon.barnetrygdmottakerId,
                created = informasjon.created,
                opptjeningsAr = informasjon.opptjeningsAr,
                status = when (informasjon.status) {
                    Barnetrygdinformasjon.Status.KLAR -> "Klar"
                    Barnetrygdinformasjon.Status.SENDT -> "Sendt"
                    Barnetrygdinformasjon.Status.IKKE_SEND -> "Ikke send"
                },
                feiltypeKlasse = informasjon.feiltypeKlasse(),
                exceptionType = informasjon.exceptionType()
            )
        }

        private fun Barnetrygdinformasjon.feiltypeKlasse() = when (feilinformasjon.firstOrNull()) {
            is Feilinformasjon.UgyldigIdent -> "UgyldigIdent"
            is Feilinformasjon.FeilIDataGrunnlag -> "FeilIDataGrunnlag"
            is Feilinformasjon.OverlappendeBarnetrygdperioder -> "OverlappendeBarnetrygdperioder"
            is Feilinformasjon.OverlappendeHjelpestønadperioder -> "OverlappendeHjelpestønadperioder"
            null -> null
        }

        private fun Barnetrygdinformasjon.exceptionType() = when (val feil = feilinformasjon.firstOrNull()) {
            is Feilinformasjon.UgyldigIdent -> feil.exceptionType
            is Feilinformasjon.FeilIDataGrunnlag -> feil.exceptionType
            is Feilinformasjon.OverlappendeBarnetrygdperioder -> feil.exceptionType
            is Feilinformasjon.OverlappendeHjelpestønadperioder -> feil.exceptionType
            null -> null
        }
    }
}
