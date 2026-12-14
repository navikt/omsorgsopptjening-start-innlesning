package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain

import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import com.github.tomakehurst.wiremock.junit5.WireMockExtension
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.ok
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.CorrelationId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.InnlesingId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.deserialize
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.Feilinformasjon.OverlappendeBarnetrygdperioder
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.Feilinformasjon.OverlappendeHjelpestønadperioder
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.Feilinformasjon.UgyldigIdent
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.PersongrunnlagMelding
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.SpringContextTest
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdinformasjon.Status
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.BarnetrygdmottakerService.RestartResultat
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.BarnetrygdinformasjonRepository
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.BarnetrygdmottakerRepository
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.InnlesingRepository
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.barnetrygd.WiremockFagsak
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.barnetrygd.`hent-barnetrygd-med-fagsaker`
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.pdl.`pdl error not_found`
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.pdl.pdl
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.pdl.`pdl fnr fra query`
import org.apache.kafka.clients.producer.ProducerRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.mockito.BDDMockito.given
import org.mockito.kotlin.argumentCaptor
import java.time.YearMonth
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import java.time.Instant
import java.util.concurrent.CompletableFuture

class BarnetrygdmottakerFeilinformasjonTest : SpringContextTest.NoKafka() {

    @Autowired
    private lateinit var barnetrygdmottakerService: BarnetrygdmottakerService

    @Autowired
    private lateinit var sendTilBestemService: SendTilBestemService

    @Autowired
    private lateinit var barnetrygdmottakerRepository: BarnetrygdmottakerRepository

    @Autowired
    private lateinit var barnetrygdinformasjonRepository: BarnetrygdinformasjonRepository

    @Autowired
    private lateinit var innlesingRepository: InnlesingRepository

    @Test
    fun `status settes til KLAR ved overlappende barnetrygdperiode og meldingen sendes`() {
        wiremock.`pdl fnr fra query`()
        wiremock.`hent-barnetrygd-med-overlappende-perioder`(forFnr = OMSORGSYTER)

        val kafkaCaptor = mockKafka()
        val (innlesningId, _) = persistEnMottaker(OMSORGSYTER)

        prosesserOgFrigi(innlesningId)

        val lagret = barnetrygdinformasjonRepository.finnAlle(innlesningId).single()
        assertEquals(Status.KLAR, lagret.status)
        assertEquals(OverlappendeBarnetrygdperioder::class, lagret.feilinformasjon.first()::class)

        sendTilBestemService.sendTilBestem()

        val sendt = deserialize<PersongrunnlagMelding>(kafkaCaptor.firstValue.value())
        assertEquals(OMSORGSYTER.value, sendt.omsorgsyter)
        assertEquals(1, sendt.feilinfo.size)
        assertEquals(
            OverlappendeBarnetrygdperioder::class,
            sendt.feilinfo.first()::class,
        )
    }

    @Test
    fun `status settes til KLAR ved overlappende hjelpestønadperioder og meldingen sendes`() {
        wiremock.`pdl fnr fra query`()
        wiremock.`hent-barnetrygd-mottatt-tolv-måneder`(forFnr = OMSORGSYTER)
        wiremock.`hent-hjelpestønad-med-overlappende-perioder`(forFnr = OMSORGSMOTTAKER)

        val kafkaCaptor = mockKafka()
        val (innlesningId, _) = persistEnMottaker(OMSORGSYTER)

        prosesserOgFrigi(innlesningId)

        val lagret = barnetrygdinformasjonRepository.finnAlle(innlesningId).single()
        assertEquals(Status.KLAR, lagret.status)
        assertEquals(OverlappendeHjelpestønadperioder::class, lagret.feilinformasjon.first()::class)

        sendTilBestemService.sendTilBestem()

        val sendt = deserialize<PersongrunnlagMelding>(kafkaCaptor.firstValue.value())
        assertEquals(OMSORGSYTER.value, sendt.omsorgsyter)
        assertEquals(1, sendt.feilinfo.size)
        assertEquals(OverlappendeHjelpestønadperioder::class, sendt.feilinfo.first()::class)
    }


    @Test
    fun `status settes til KLAR ved ugyldig omsorgsmottaker-ident og meldingen sendes`() {
        wiremock.pdl(OMSORGSYTER, emptyList())
        wiremock.`pdl error not_found`(OMSORGSMOTTAKER.value)
        wiremock.`hent-barnetrygd-mottatt-tolv-måneder`(forFnr = OMSORGSYTER)

        val kafkaCaptor = mockKafka()
        val (innlesningId, _) = persistEnMottaker(OMSORGSYTER)

        prosesserOgFrigi(innlesningId)

        val lagret = barnetrygdinformasjonRepository.finnAlle(innlesningId).single()
        assertEquals(Status.KLAR, lagret.status)
        assertEquals(UgyldigIdent::class, lagret.feilinformasjon.first()::class)

        sendTilBestemService.sendTilBestem()

        val sendt = deserialize<PersongrunnlagMelding>(kafkaCaptor.firstValue.value())
        assertEquals(OMSORGSYTER.value, sendt.omsorgsyter)
        assertEquals(1, sendt.feilinfo.size)
        assertEquals(UgyldigIdent::class, sendt.feilinfo.first()::class)
    }

    @Test
    fun `skal kunne prosessere og overskrive feilinformasjon etter restart`() {
        wiremock.`pdl fnr fra query`()
        wiremock.`hent-barnetrygd-mottatt-tolv-måneder`(forFnr = OMSORGSYTER)
        wiremock.`hent-hjelpestønad-med-overlappende-perioder`(forFnr = OMSORGSMOTTAKER)

        val (innlesningId, mottaker) = persistEnMottaker(OMSORGSYTER)
        val førsteProsessering = prosesserOgFrigi(innlesningId)
        val førsteLagret = barnetrygdinformasjonRepository.finnAlle(innlesningId).single()

        sendTilBestemService.sendTilBestem()

        wiremock.`hent-barnetrygd-med-overlappende-perioder`(forFnr = OMSORGSYTER)
        val restartResultat = barnetrygdmottakerService.restart(id = mottaker.id, melding = "overskriv feilinformasjon")
        val andreProsessering = prosesserOgFrigi(innlesningId)
        val andreLagret = barnetrygdinformasjonRepository.finnAlle(innlesningId).single()

        assertEquals(1, førsteProsessering?.size)
        assertEquals(RestartResultat.RESTARTET, restartResultat)
        assertEquals(1, andreProsessering?.size)

        assertEquals(førsteLagret.id, andreLagret.id)
        assertEquals(OverlappendeHjelpestønadperioder::class, førsteLagret.feilinformasjon.single()::class)
        assertEquals(OverlappendeBarnetrygdperioder::class, andreLagret.feilinformasjon.single()::class)
    }


    private fun prosesserOgFrigi(innlesningId: InnlesingId): List<Barnetrygdmottaker>? =
        barnetrygdmottakerService.prosesserOgFrigi(
            barnetrygdmottakerRepository.finnNesteTilBehandling(
                innlesningId,
                10
            )
        )

    private fun persistEnMottaker(mottakerIdent: Ident): Pair<InnlesingId, Barnetrygdmottaker.Mottatt> {
        val innlesingId = insertFullførtInnlesing(forventetAntall = 1).id
        val mottaker = insertMottaker(mottakerIdent, innlesingId)
        return innlesingId to mottaker
    }

    private fun insertFullførtInnlesing(forventetAntall: Long = 1): BarnetrygdInnlesing {
        val bestiltInnlesning = innlesingRepository.bestilt(
            BarnetrygdInnlesing.Bestilt(
                id = InnlesingId.generate(),
                år = År(INNLESING_AR),
                forespurtTidspunkt = Instant.now(),
            )
        )
        val startetInnlesning = innlesingRepository.start(bestiltInnlesning.startet(forventetAntall))
        return innlesingRepository.fullført(startetInnlesning.ferdig())
    }

    private fun insertMottaker(mottakerId: Ident, innlesingId: InnlesingId): Barnetrygdmottaker.Mottatt =
        barnetrygdmottakerRepository.insert(
            Barnetrygdmottaker.Transient(
                ident = mottakerId,
                correlationId = CorrelationId.generate(),
                innlesingId = innlesingId,
            )
        )

    private fun mockKafka() = argumentCaptor<ProducerRecord<String, String>> {}
        .also { captor ->
            given(kafkaTemplate.send(captor.capture())).willAnswer {
                CompletableFuture.completedFuture(it.arguments[0])
            }
        }

    private fun WireMockExtension.`hent-barnetrygd-med-overlappende-perioder`(forFnr: Ident) {
        `hent-barnetrygd-med-fagsaker`(
            forFnr = forFnr,
            fagsaker = listOf(
                WiremockFagsak(
                    eier = forFnr,
                    perioder = listOf(
                        WiremockFagsak.BarnetrygdPeriode(
                            personIdent = OMSORGSMOTTAKER,
                            stønadFom = YearMonth.of(INNLESING_AR, 3),
                            stønadTom = YearMonth.of(INNLESING_AR, 10),
                            utbetaltPerMnd = 1000,
                        ),
                        WiremockFagsak.BarnetrygdPeriode(
                            personIdent = OMSORGSMOTTAKER,
                            stønadFom = YearMonth.of(INNLESING_AR, 5),
                            stønadTom = YearMonth.of(INNLESING_AR, 11),
                            utbetaltPerMnd = 2000,
                        ),
                    )
                ),
            )
        )
    }

    private fun WireMockExtension.`hent-barnetrygd-mottatt-tolv-måneder`(forFnr: Ident) {
        `hent-barnetrygd-med-fagsaker`(
            forFnr = forFnr,
            fagsaker = listOf(
                WiremockFagsak(
                    eier = forFnr,
                    perioder = listOf(
                        WiremockFagsak.BarnetrygdPeriode(
                            personIdent = OMSORGSMOTTAKER,
                            stønadFom = YearMonth.of(INNLESING_AR, 1),
                            stønadTom = YearMonth.of(INNLESING_AR, 12),
                            utbetaltPerMnd = 2000,
                        ),
                    )
                ),
            )
        )
    }

    private fun WireMockExtension.`hent-hjelpestønad-med-overlappende-perioder`(forFnr: Ident) {
        this.stubFor(
            post(urlPathEqualTo("/api/hjelpestonad/hent"))
                .willReturn(
                    ok()
                        .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .withBody(
                            """
                                [
                                    {
                                        "id":"101",
                                        "ident":"${forFnr.value}",
                                        "fom":"$INNLESING_AR-01",
                                        "tom":"$INNLESING_AR-08",
                                        "omsorgstype":"FORHØYET_SATS_3"
                                    },
                                    {
                                        "id":"102",
                                        "ident":"${forFnr.value}",
                                        "fom":"$INNLESING_AR-05",
                                        "tom":"$INNLESING_AR-12",
                                        "omsorgstype":"FORHØYET_SATS_4"
                                    }
                                ]
                            """.trimIndent()
                        )
                )
        )
    }

    companion object {
        const val INNLESING_AR = 2023
        val OMSORGSYTER = Ident("12345678910")
        val OMSORGSMOTTAKER = Ident("09876543210")

        @JvmField
        @RegisterExtension
        val wiremock: WireMockExtension = WireMockExtension.newInstance()
            .options(WireMockConfiguration.wireMockConfig().port(WIREMOCK_PORT))
            .build()!!
    }
}
