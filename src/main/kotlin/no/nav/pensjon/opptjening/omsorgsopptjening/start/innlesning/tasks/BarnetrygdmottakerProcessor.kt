package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.tasks

import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.BarnetrygdmottakerService
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.BarnetrygdmottakerRepository
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.unleash.NavUnleashConfig
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.unleash.UnleashWrapper
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.metrics.Metrikker
import org.slf4j.LoggerFactory
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

class BarnetrygdmottakerProcessor(
    private val taskExecutor: ThreadPoolTaskExecutor,
    private val service: BarnetrygdmottakerService,
    private val metrikker: Metrikker,
    private val unleash: UnleashWrapper,
) {
    companion object {
        private val log = LoggerFactory.getLogger(BarnetrygdmottakerProcessor::class.java)
    }

    // Henter et snapshot av fullførte innlesinger, itererer i kø-rekkefølge og legger innlesing bakerst igjen så lenge den fortsatt har låsbare mottakere.
    fun processAllAvailableBarnetrygdMottakere() {
        if (!isEnabled()) return

        log.info("Prosesserer alle tilgjengelige barnetrygdmottakere")
        val aktiveInnlesinger = ArrayDeque(service.hentAlleFullførteInnlesningIder())

        while (aktiveInnlesinger.isNotEmpty() && isEnabled()) {
            val currentInnlesning = aktiveInnlesinger.removeFirst()

            val time1 = System.currentTimeMillis()
            val låste = service.låsForBehandling(currentInnlesning)
            val time2 = System.currentTimeMillis()

            val antallBarnetrygdmottakere = låste.data.size

            if (antallBarnetrygdmottakere > 0) {
                log.info("processAllAvailableBarnetrygdMottakere:time: innlesingId=$currentInnlesning låste.data.size=${antallBarnetrygdmottakere} lås=${time2 - time1}")
                schedulerProsessering(låste)
                aktiveInnlesinger.addLast(currentInnlesning)
            } else {
                log.debug("Ingen låsbare barnetrygdmottakere for innlesingId={}", currentInnlesning)
            }
        }
    }

    private fun schedulerProsessering(it: BarnetrygdmottakerRepository.Locked) {
        // Forutsetter at rejection handler i taskExecutor er CallerRunsPolicy, som medfører at
        // prosesseringen blir gjort synkront her hvis executor'en er full
        taskExecutor.execute {
            metrikker.tellBarnetrygdmottakerStatus {
                log.info("Prosesser og frigi barnetrygdmottakere i tråden ${Thread.currentThread().name}")
                val time1 = System.currentTimeMillis()
                val mottakere = service.prosesserOgFrigi(it)
                val time2 = System.currentTimeMillis()
                log.info("taskExecutor.execute: service.prosesserOgFrigi: time=${time2 - time1}")
                mottakere
            }
        }
    }

    private fun isEnabled(): Boolean {
        return unleash.isEnabled(NavUnleashConfig.Feature.PROSESSER_BARNETRYGDMOTTAKER)
    }
}
