package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.endringshistorikk

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class HistorikkInnslagTest {


    @Test
    fun `finnUtfortAv prioriterer navIdent`() {
        val tokenInfo = HistorikkInnslag.TokenInfo(
            navIdent = "nav-ident",
            azpName = "app-navn",
            azp = "app-id",
            appId = "legacy-app-id",
            subject = "subject",
        )

        assertThat(tokenInfo.finnUtfortAv()).isEqualTo("nav-ident")
    }

    @Test
    fun `finnUtfortAv bruker azpName nar navIdent er blank`() {
        val tokenInfo = HistorikkInnslag.TokenInfo(
            navIdent = " ",
            azpName = "app-navn",
            azp = "app-id",
            appId = "legacy-app-id",
            subject = "subject",
        )

        assertThat(tokenInfo.finnUtfortAv()).isEqualTo("app-navn")
    }

    @Test
    fun `finnUtfortAv returnerer null nar alle prioriterte claims er tomme`() {
        val tokenInfo = HistorikkInnslag.TokenInfo(
            navIdent = " ",
            azpName = null,
            azp = "",
            appId = "   ",
            subject = null,
        )

        assertThat(tokenInfo.finnUtfortAv()).isNull()
    }
}
