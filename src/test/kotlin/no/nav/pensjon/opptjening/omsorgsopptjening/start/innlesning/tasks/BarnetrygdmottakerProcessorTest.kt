package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.tasks

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.CorrelationId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.InnlesingId
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdmottaker
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.BarnetrygdmottakerService
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Ident
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.BarnetrygdmottakerRepository
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.unleash.NavUnleashConfig
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.unleash.UnleashWrapper
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.metrics.Metrikker
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.time.Instant
import java.util.UUID

class BarnetrygdmottakerProcessorTest {

    private val taskExecutor: ThreadPoolTaskExecutor = mock()
    private val service: BarnetrygdmottakerService = mock()
    private val unleash: UnleashWrapper = mock()
    private val metrikker = Metrikker(SimpleMeterRegistry())

    private val processor = BarnetrygdmottakerProcessor(
        taskExecutor = taskExecutor,
        service = service,
        metrikker = metrikker,
        unleash = unleash,
    )

    @BeforeEach
    fun setUp() {
        whenever(unleash.isEnabled(NavUnleashConfig.Feature.PROSESSER_BARNETRYGDMOTTAKER)).thenReturn(true)
        doAnswer { invocation ->
            invocation.getArgument<Runnable>(0).run()
            null
        }.whenever(taskExecutor).execute(any())
    }

    @Test
    fun `innlesing med data legges bakerst og fases ut når tom`() {
        val innlesingId1 = InnlesingId.generate()
        val innlesingId2 = InnlesingId.generate()
        whenever(service.hentAlleFullførteInnlesningIder())
            .thenReturn(listOf(innlesingId1, innlesingId2))
        whenever(service.låsForBehandling(innlesingId1))
            .thenReturn(låste(innlesingId1, 1), låste(innlesingId1, 0))
        whenever(service.låsForBehandling(innlesingId2))
            .thenReturn(låste(innlesingId2, 0))
        whenever(service.prosesserOgFrigi(any())).thenReturn(emptyList())

        processor.processAllAvailableBarnetrygdMottakere()

        val inOrder = inOrder(service)
        inOrder.verify(service).låsForBehandling(innlesingId1)
        inOrder.verify(service).låsForBehandling(innlesingId2)
        inOrder.verify(service).låsForBehandling(innlesingId1)
        verify(taskExecutor, times(1)).execute(any())
        verify(service, times(1)).prosesserOgFrigi(any())
    }

    @Test
    fun `gjør ingenting når prosessering er disabled selv om det finnes innlesinger`() {
        whenever(unleash.isEnabled(NavUnleashConfig.Feature.PROSESSER_BARNETRYGDMOTTAKER)).thenReturn(false)
        whenever(service.hentAlleFullførteInnlesningIder()).thenReturn(listOf(InnlesingId.generate()))

        processor.processAllAvailableBarnetrygdMottakere()

        verifyNoInteractions(service)
        verify(taskExecutor, never()).execute(any())
    }

    private fun låste(innlesingId: InnlesingId, antall: Int): BarnetrygdmottakerRepository.Locked {
        return BarnetrygdmottakerRepository.Locked(
            lockId = UUID.randomUUID(),
            data = (1..antall).map { mottatt(innlesingId) }
        )
    }

    private fun mottatt(innlesingId: InnlesingId): Barnetrygdmottaker.Mottatt {
        return Barnetrygdmottaker.Mottatt(
            id = UUID.randomUUID(),
            opprettet = Instant.now(),
            ident = Ident("12345678910"),
            correlationId = CorrelationId.generate(),
            innlesingId = innlesingId,
            år = 2023
        )
    }
}
