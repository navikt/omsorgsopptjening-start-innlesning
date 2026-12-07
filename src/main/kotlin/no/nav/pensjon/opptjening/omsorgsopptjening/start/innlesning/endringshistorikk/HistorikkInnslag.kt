package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.endringshistorikk

import java.time.Instant

data class HistorikkInnslag(
    val utfortAv: String,
    val tidspunkt: Instant,
    val requestPath: String? = null,
    val requestMethod: String? = null,
    val tokenInfo: TokenInfo? = null,
    val appVersjon: String? = null,
) {
    data class TokenInfo(
        val issuer: String? = null,
        val subject: String? = null,
        val azp: String? = null,
        val azpName: String? = null,
        val appId: String? = null,
        val oid: String? = null,
        val navIdent: String? = null,
    ) {

        fun finnUtfortAv(): String? = claimsInPriorityOrder().firstOrNull { !it.isNullOrBlank() }

        private fun claimsInPriorityOrder() = sequenceOf(navIdent, azpName, azp, appId, subject)

    }
}