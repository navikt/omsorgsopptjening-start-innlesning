package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.endringshistorikk

import no.nav.security.token.support.core.context.TokenValidationContextHolder
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.servlet.HandlerMapping
import java.time.Clock
import java.time.Instant

interface HistorikkInnslagFactory {
    fun create(): HistorikkInnslag
}

@Component
class HistorikkInnslagFactoryImpl(
    @Value($$"${NAIS_APP_IMAGE:unknown}") private val appVersion: String = "unknown",
    @Value($$"${NAIS_APP_NAME:SYSTEM}") private val naisAppName: String = "SYSTEM",
    private val clock: Clock = Clock.systemUTC(),
    private val tokenValidationContextHolder: TokenValidationContextHolder,
) : HistorikkInnslagFactory {

    override fun create(): HistorikkInnslag {
        val requestAttributes = getRequestAttributes() ?: return HistorikkInnslag(
            utfortAv = naisAppName,
            tidspunkt = Instant.now(clock),
            appVersjon = appVersion,
        )

        val path = requestAttributes.matchingPath()
        val method = requestAttributes.request.method
        val tokenInfo = hentTokenInfo()
        val utfortAv = tokenInfo?.finnUtfortAv() ?: UKJENT_VERDI

        return HistorikkInnslag(
            utfortAv = utfortAv,
            tidspunkt = Instant.now(clock),
            requestPath = path,
            requestMethod = method,
            tokenInfo = tokenInfo,
            appVersjon = appVersion,
        )
    }

    private fun getRequestAttributes() = RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes

    // Bruker Spring sitt route-mønster (f.eks. /api/{id}) i stedet for rå request-URI fra brukerinput.
    private fun ServletRequestAttributes.matchingPath(): String? =
        request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) as? String

    // Foreløpig støtter vi kun Azure-issuer i app-/NAIS-konfigurasjonen. Ved utvidelser må denne logikken oppdateres.
    private fun hentTokenInfo(): HistorikkInnslag.TokenInfo? {
        val tokenValidationContext = tokenValidationContextHolder.getTokenValidationContext()
        if (!tokenValidationContext.hasTokenFor(AZURE_ISSUER)) return null
        val claims = tokenValidationContext.getClaims(AZURE_ISSUER)

        return HistorikkInnslag.TokenInfo(
            issuer = claims.getStringClaim(ISSUER_CLAIM),
            subject = claims.getStringClaim(SUBJECT_CLAIM),
            azp = claims.getStringClaim(AZP_CLAIM),
            azpName = claims.getStringClaim(AZP_NAME_CLAIM),
            appId = claims.getStringClaim(APP_ID_CLAIM),
            oid = claims.getStringClaim(OID_CLAIM),
            navIdent = claims.getStringClaim(NAV_IDENT_CLAIM),
        )
    }

    private companion object {
        const val UKJENT_VERDI = "UKJENT"
        const val AZURE_ISSUER = "azure"
        const val ISSUER_CLAIM = "iss"
        const val SUBJECT_CLAIM = "sub"
        const val AZP_CLAIM = "azp"
        const val AZP_NAME_CLAIM = "azp_name"
        const val APP_ID_CLAIM = "appid"
        const val OID_CLAIM = "oid"
        const val NAV_IDENT_CLAIM = "NAVident"
    }
}
