package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.endringshistorikk

import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
import no.nav.security.token.support.core.context.TokenValidationContext
import no.nav.security.token.support.core.context.TokenValidationContextHolder
import no.nav.security.token.support.core.jwt.JwtToken
import no.nav.security.token.support.core.jwt.JwtTokenClaims
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.servlet.HandlerMapping
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class HistorikkInnslagFactoryTest {

    @AfterEach
    fun tearDown() {
        RequestContextHolder.resetRequestAttributes()
    }

    @Test
    fun `create bruker requestdata og tokenclaims`() {
        val tokenValidationContextHolder = mock<TokenValidationContextHolder>()
        whenever(tokenValidationContextHolder.getTokenValidationContext())
            .thenReturn(tokenValidationContextForAzure(navIdent = NAV_IDENT, azpName = APP_NAVN))

        RequestContextHolder.setRequestAttributes(
            ServletRequestAttributes(
                MockHttpServletRequest().apply {
                    method = "POST"
                    setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, API_HISTORIKK_PATH)
                }
            )
        )

        val factory = HistorikkInnslagFactoryImpl(
            appVersion = APP_VERSION,
            naisAppName = APP_NAME,
            clock = fixedClock,
            tokenValidationContextHolder = tokenValidationContextHolder,
        )

        val innslag = factory.create()

        assertThat(innslag.utfortAv).isEqualTo(NAV_IDENT)
        assertThat(innslag.tidspunkt).isEqualTo(fixedInstant)
        assertThat(innslag.requestMethod).isEqualTo("POST")
        assertThat(innslag.requestPath).isEqualTo(API_HISTORIKK_PATH)
        assertThat(innslag.appVersjon).isEqualTo(APP_VERSION)
        assertThat(innslag.tokenInfo).isNotNull
        assertThat(innslag.tokenInfo?.navIdent).isEqualTo(NAV_IDENT)
    }

    @Test
    fun `create bruker systeminnslag nar request context mangler`() {
        val tokenValidationContextHolder = mock<TokenValidationContextHolder>()

        val factory = HistorikkInnslagFactoryImpl(
            appVersion = APP_VERSION,
            naisAppName = "SYSTEM",
            clock = fixedClock,
            tokenValidationContextHolder = tokenValidationContextHolder,
        )

        val innslag = factory.create()

        assertThat(innslag.utfortAv).isEqualTo("SYSTEM")
        assertThat(innslag.tidspunkt).isEqualTo(fixedInstant)
        assertThat(innslag.requestMethod).isNull()
        assertThat(innslag.requestPath).isNull()
        assertThat(innslag.tokenInfo).isNull()
        assertThat(innslag.appVersjon).isEqualTo(APP_VERSION)
    }

    @Test
    fun `create setter utfortAv til UKJENT nar azure token mangler prioriterte claims`() {
        val tokenValidationContextHolder = mock<TokenValidationContextHolder>()
        whenever(tokenValidationContextHolder.getTokenValidationContext())
            .thenReturn(
                tokenValidationContextForAzure(
                    navIdent = " ",
                    azpName = " ",
                    azp = " ",
                    appId = " ",
                    subject = " ",
                )
            )

        RequestContextHolder.setRequestAttributes(
            ServletRequestAttributes(
                MockHttpServletRequest().apply {
                    method = "POST"
                    setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, API_HISTORIKK_PATH)
                }
            )
        )

        val factory = HistorikkInnslagFactoryImpl(
            appVersion = APP_VERSION,
            naisAppName = APP_NAME,
            clock = fixedClock,
            tokenValidationContextHolder = tokenValidationContextHolder,
        )

        val innslag = factory.create()

        assertThat(innslag.utfortAv).isEqualTo("UKJENT")
        assertThat(innslag.tokenInfo).isNotNull
    }

    private fun tokenValidationContextForAzure(
        navIdent: String,
        azpName: String,
        azp: String = "app-id",
        appId: String = "legacy-app-id",
        subject: String = "subject",
    ): TokenValidationContext {
        val claimsSet = JWTClaimsSet.Builder()
            .issuer("https://login.microsoftonline.com/tenant/v2.0")
            .subject(subject)
            .claim("azp", azp)
            .claim("azp_name", azpName)
            .claim("appid", appId)
            .claim("oid", "oid-123")
            .claim("NAVident", navIdent)
            .build()

        val jwtTokenClaims = JwtTokenClaims(claimsSet)
        val jwt = PlainJWT(claimsSet)
        val jwtToken = JwtToken("encoded-token", jwt, jwtTokenClaims)

        return TokenValidationContext(mapOf("azure" to jwtToken))
    }

    private companion object {
        const val NAV_IDENT = "Z123456"
        const val APP_NAVN = "app-navn"
        const val APP_VERSION = "1.2.3"
        const val APP_NAME = "omsorgsopptjening-start-innlesning"
        const val API_HISTORIKK_PATH = "/api/historikk/{id}"
        val fixedInstant: Instant = Instant.parse("2026-12-04T09:00:00Z")
        val fixedClock: Clock = Clock.fixed(fixedInstant, ZoneOffset.UTC)
    }
}
