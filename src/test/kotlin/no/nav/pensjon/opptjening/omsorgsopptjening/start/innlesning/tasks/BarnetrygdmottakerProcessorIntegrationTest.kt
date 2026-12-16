package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.tasks

import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import com.github.tomakehurst.wiremock.junit5.WireMockExtension
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.CorrelationId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.InnlesingId
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.SpringContextTest
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.BarnetrygdInnlesing
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdinformasjon.Status
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdmottaker
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.BarnetrygdmottakerService
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Ident
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.SendTilBestemService
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.År
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.BarnetrygdinformasjonRepository
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.BarnetrygdmottakerRepository
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.InnlesingRepository
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.unleash.UnleashWrapper
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.barnetrygd.WiremockFagsak
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.barnetrygd.`hent-barnetrygd-med-fagsaker`
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.hjelpestønad.`hent hjelpestønad ok - har hjelpestønad`
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.external.pdl.`pdl fnr fra query`
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.metrics.Metrikker
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.time.Instant
import java.time.YearMonth
import java.util.concurrent.ThreadPoolExecutor
import kotlin.collections.forEach

@Import(BarnetrygdmottakerProcessorIntegrationTest.TestConfig::class)
class BarnetrygdmottakerProcessorIntegrationTest : SpringContextTest.NoKafka() {

    @Autowired
    private lateinit var barnetrygdmottakerProcessor: BarnetrygdmottakerProcessor

    @Autowired
    private lateinit var sendTilBestemService: SendTilBestemService

    @Autowired
    private lateinit var barnetrygdmottakerRepository: BarnetrygdmottakerRepository

    @Autowired
    private lateinit var barnetrygdinformasjonRepository: BarnetrygdinformasjonRepository

    @Autowired
    private lateinit var innlesingRepository: InnlesingRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `Prosesserer flere innlesinger og går ut når det ikke er flere mottakere å prosessere`() {
        wiremock.`pdl fnr fra query`()
        wiremock.`hent-barnetrygd-mottatt-tolv-måneder`(forFnr = OMSORGSYTER1)
        wiremock.`hent-barnetrygd-mottatt-tolv-måneder`(forFnr = OMSORGSYTER2)
        wiremock.`hent hjelpestønad ok - har hjelpestønad`()

        val innlesningId1 = lagInnlesningOgPersistMottakere(listOf(OMSORGSYTER1))
        val innlesningId2 = lagInnlesningOgPersistMottakere(listOf(OMSORGSYTER2))
        val innlesningId3 = lagInnlesningOgPersistMottakere(listOf())

        barnetrygdmottakerProcessor.processAllAvailableBarnetrygdMottakere()
        await(timeoutMs = 10_000) {
            barnetrygdinformasjonRepository.finnAlle(innlesningId1).size == 1 &&
                    barnetrygdinformasjonRepository.finnAlle(innlesningId2).size == 1
        }

        val informasjonInnlesning1 = barnetrygdinformasjonRepository.finnAlle(innlesningId1)
        val informasjonInnlesning2 = barnetrygdinformasjonRepository.finnAlle(innlesningId2)
        val informasjonInnlesning3 = barnetrygdinformasjonRepository.finnAlle(innlesningId3)

        assertEquals(1, informasjonInnlesning1.size)
        assertEquals(1, informasjonInnlesning2.size)
        assertEquals(0, informasjonInnlesning3.size)

        val informasjon1 = informasjonInnlesning1.single()
        val informasjon2 = informasjonInnlesning2.single()

        assertEquals(Status.KLAR, informasjon1.status)
        assertEquals(Status.KLAR, informasjon2.status)
    }

    @Test
    fun `frigir lock etter prosessering av en mottaker`() {
        wiremock.`pdl fnr fra query`()
        wiremock.`hent-barnetrygd-mottatt-tolv-måneder`(forFnr = OMSORGSYTER1)
        wiremock.`hent hjelpestønad ok - har hjelpestønad`()

        val innlesningId = insertFullførtInnlesing(forventetAntall = 1).id
        val mottaker = insertMottaker(OMSORGSYTER1, innlesningId)

        barnetrygdmottakerProcessor.processAllAvailableBarnetrygdMottakere()
        await(timeoutMs = 10_000) {
            barnetrygdinformasjonRepository.finnAlle(innlesningId).size == 1
        }

        val lock = jdbcTemplate.queryForMap(
            "select lockid, locktime from barnetrygdmottaker where id = ?",
            mottaker.id
        )

        assertNull(lock["lockid"])
        assertNull(lock["locktime"])
    }

    @Test
    fun `feil i en innlesing stopper ikke prosessering av neste`() {
        wiremock.`pdl fnr fra query`()
        // Ingen barnetrygd-stub for OMSORGSYTER1 -> denne skal feile og settes til retry
        wiremock.`hent-barnetrygd-mottatt-tolv-måneder`(forFnr = OMSORGSYTER2)
        wiremock.`hent hjelpestønad ok - har hjelpestønad`()

        val innlesningIdFeil = insertFullførtInnlesing(forventetAntall = 1).id
        val mottakerFeil = insertMottaker(OMSORGSYTER1, innlesningIdFeil)
        val innlesningIdOk = insertFullførtInnlesing(forventetAntall = 1).id
        insertMottaker(OMSORGSYTER2, innlesningIdOk)

        barnetrygdmottakerProcessor.processAllAvailableBarnetrygdMottakere()
        await(timeoutMs = 10_000) {
            barnetrygdinformasjonRepository.finnAlle(innlesningIdOk).size == 1
        }

        val infoFeil = barnetrygdinformasjonRepository.finnAlle(innlesningIdFeil)
        val infoOk = barnetrygdinformasjonRepository.finnAlle(innlesningIdOk)
        val oppdatertFeil = barnetrygdmottakerRepository.find(mottakerFeil.id)

        assertEquals(0, infoFeil.size)
        assertEquals(1, infoOk.size)
        assertTrue(oppdatertFeil?.status is Barnetrygdmottaker.Status.Retry)
    }


    private fun lagInnlesningOgPersistMottakere(mottakereIder: List<Ident>): InnlesingId {
        return insertFullførtInnlesing(forventetAntall = mottakereIder.size.toLong()).id.also { id ->
            mottakereIder.forEach { mottakerId ->
                insertMottaker(mottakerId, id)
            }
        }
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

    private fun insertMottaker(mottakerId: Ident, innlesingId: InnlesingId): Barnetrygdmottaker.Mottatt {
        return barnetrygdmottakerRepository.insert(
            Barnetrygdmottaker.Transient(
                ident = mottakerId,
                correlationId = CorrelationId.generate(),
                innlesingId = innlesingId,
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

    companion object {
        const val INNLESING_AR = 2023
        val OMSORGSYTER1 = Ident("12345678911")
        val OMSORGSYTER2 = Ident("12345678912")
        val OMSORGSMOTTAKER = Ident("09876543210")

        @JvmField
        @RegisterExtension
        val wiremock: WireMockExtension = WireMockExtension.newInstance()
            .options(WireMockConfiguration.wireMockConfig().port(WIREMOCK_PORT))
            .build()!!
    }

    @TestConfiguration
    class TestConfig {
        @Bean("scheduledTasksExecutor")
        fun scheduledTasksExecutor(): ThreadPoolTaskExecutor {
            return ThreadPoolTaskExecutor().apply {
                corePoolSize = 1
                maxPoolSize = 1
                queueCapacity = 25
                setRejectedExecutionHandler(ThreadPoolExecutor.CallerRunsPolicy())
                setThreadNamePrefix("TestScheduledTasksExecutor-")
                initialize()
            }
        }

        @Bean
        fun barnetrygdmottakerProcessor(
            @Qualifier("scheduledTasksExecutor") taskExecutor: ThreadPoolTaskExecutor,
            service: BarnetrygdmottakerService,
            metrikker: Metrikker,
            unleash: UnleashWrapper,
        ): BarnetrygdmottakerProcessor {
            return BarnetrygdmottakerProcessor(
                taskExecutor = taskExecutor,
                service = service,
                metrikker = metrikker,
                unleash = unleash,
            )
        }
    }
}
