package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.endringshistorikk

import com.nimbusds.jose.JOSEObjectType
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.SpringContextTest
import no.nav.security.mock.oauth2.MockOAuth2Server
import no.nav.security.mock.oauth2.token.DefaultOAuth2TokenCallback
import no.nav.security.token.support.core.api.Protected
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@AutoConfigureMockMvc
@Import(HistorikkInnslagFactoryIntegrationTest.TestHistorikkController::class)
class HistorikkInnslagFactoryIntegrationTest : SpringContextTest.NoKafka() {

    @Autowired
    private lateinit var oauth2Server: MockOAuth2Server

    @Autowired
    private lateinit var mvc: MockMvc

    @Test
    fun `factory bruker NAVident i OBO-flyt`() {
        mvc.perform(
            get("/test/historikkinnslag/testkilde")
                .header(
                    HttpHeaders.AUTHORIZATION, azureBearerToken(
                        mapOf(
                            "NAVident" to "Z123456",
                            "azp_name" to "app-navn",
                        )
                    )
                )
                .accept(MediaType.APPLICATION_JSON)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.utfortAv").value("Z123456"))
            .andExpect(jsonPath("$.requestMethod").value("GET"))
            .andExpect(jsonPath("$.requestPath").value("/test/historikkinnslag/{kilde}"))
            .andExpect(jsonPath("$.tokenInfo.navIdent").value("Z123456"))
            .andExpect(jsonPath("$.tokenInfo.azpName").value("app-navn"))
    }

    @Test
    fun `factory bruker azp_name i systemflyt uten NAVident`() {
        mvc.perform(
            get("/test/historikkinnslag/testkilde")
                .header(
                    HttpHeaders.AUTHORIZATION, azureBearerToken(
                        mapOf(
                            "azp_name" to "system-app",
                            "azp" to "system-client-id",
                        )
                    )
                )
                .accept(MediaType.APPLICATION_JSON)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.utfortAv").value("system-app"))
            .andExpect(jsonPath("$.tokenInfo.navIdent").doesNotExist())
            .andExpect(jsonPath("$.tokenInfo.azpName").value("system-app"))
    }

    private fun azureBearerToken(claims: Map<String, Any>): String =
        "Bearer " + oauth2Server.issueToken(
            "azure",
            "theclientid",
            DefaultOAuth2TokenCallback(
                "azure",
                "subject",
                JOSEObjectType.JWT.type,
                listOf("appClientId"),
                claims,
                3600,
            ),
        ).serialize()

    @Protected
    @RestController
    class TestHistorikkController(
        private val historikkInnslagFactory: HistorikkInnslagFactory,
    ) {
        @GetMapping("/test/historikkinnslag/{kilde}")
        fun getHistorikkInnslag(@PathVariable kilde: String): HistorikkInnslag =
            historikkInnslagFactory.create()
    }
}
