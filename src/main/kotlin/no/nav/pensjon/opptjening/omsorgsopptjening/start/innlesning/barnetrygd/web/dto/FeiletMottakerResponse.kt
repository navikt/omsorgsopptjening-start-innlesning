package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.web.dto

import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdmottaker
import java.util.UUID

data class FeiletMottakerResponse(
    val barnetrygdmottakerId: UUID,
    val opptjeningsAr: Int,
    val status: String,
    val exceptionType: String? = null,
) {
    companion object {
        fun from(mottaker: Barnetrygdmottaker.Mottatt): FeiletMottakerResponse {
            return FeiletMottakerResponse(
                barnetrygdmottakerId = mottaker.id,
                opptjeningsAr = mottaker.år,
                status = mottaker.status.navn(),
                exceptionType = mottaker.sisteRetryExceptionType(),
            )
        }
    }
}

private fun Barnetrygdmottaker.Status.navn(): String {
    return when (this) {
        is Barnetrygdmottaker.Status.Klar -> "Klar"
        is Barnetrygdmottaker.Status.Restart -> "Restart"
        is Barnetrygdmottaker.Status.Ferdig -> "Ferdig"
        is Barnetrygdmottaker.Status.Retry -> "Retry"
        is Barnetrygdmottaker.Status.Avsluttet -> "Avsluttet"
        is Barnetrygdmottaker.Status.Stoppet -> "Stoppet"
        is Barnetrygdmottaker.Status.Feilet -> "Feilet"
    }
}

private fun Barnetrygdmottaker.Mottatt.sisteRetryExceptionType(): String? {
    return statushistorikk
        .filterIsInstance<Barnetrygdmottaker.Status.Retry>()
        .lastOrNull()
        ?.melding
        ?.retryMeldingTilExceptionType()
}

private fun String.retryMeldingTilExceptionType(): String? {
    val firstLine = lineSequence().firstOrNull()?.trim().orEmpty()
    if (firstLine.isEmpty()) return null
    return exceptionTypeRegex.find(firstLine)?.value
}

private val exceptionTypeRegex = Regex("""[\w$]+(\.[\w$]+)*(Exception|Error)""")
