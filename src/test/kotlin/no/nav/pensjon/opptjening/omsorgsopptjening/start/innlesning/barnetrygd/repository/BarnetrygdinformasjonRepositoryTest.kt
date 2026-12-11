package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository

import no.nav.pensjon.opptjening.omsorgsopptjening.felles.CorrelationId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.InnlesingId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.Rådata
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.RådataFraKilde
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.Kilde
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.Landstilknytning
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.Omsorgstype
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.PersongrunnlagMelding
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.SpringContextTest
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.BarnetrygdInnlesing
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdinformasjon
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdmottaker
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Ident
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.År
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import java.time.YearMonth
import java.util.UUID


class BarnetrygdinformasjonRepositoryTest : SpringContextTest.NoKafka() {

    @Autowired
    lateinit var innlesingRepository: InnlesingRepository

    @Autowired
    lateinit var barnetrygdmottakerRepository: BarnetrygdmottakerRepository

    @Autowired
    lateinit var barnetrygdinformasjonRepository: BarnetrygdinformasjonRepository

    @Test
    fun `kan lagre og hente ut en barnetrygdinformasjon`() {
        val innlesing = lagreFullførtInnlesing()
        val barnetrygdmottaker = lagreBarnetrygdmottaker(innlesing)
        val barnetrygdinformasjon = lagBarnetrygdInformasjon(barnetrygdmottaker, innlesing)
        barnetrygdinformasjonRepository.insert(barnetrygdinformasjon)
        val hentet = barnetrygdinformasjonRepository.hent(barnetrygdinformasjon.id)
        assertThat(hentet).isEqualTo(barnetrygdinformasjon)
    }

    @Test
    fun `kan låse og frigi rader`() {
        val innlesing = lagreFullførtInnlesing()
        val barnetrygdmottaker = lagreBarnetrygdmottaker(innlesing)
        val barnetrygdinformasjon1 = lagBarnetrygdInformasjon(barnetrygdmottaker, innlesing)
        val barnetrygdinformasjon2 = lagBarnetrygdInformasjon(barnetrygdmottaker, innlesing)
        val barnetrygdinformasjon3 = lagBarnetrygdInformasjon(barnetrygdmottaker, innlesing)
        val barnetrygdinformasjon4 = lagBarnetrygdInformasjon(barnetrygdmottaker, innlesing)
        barnetrygdinformasjonRepository.insert(barnetrygdinformasjon1)
        barnetrygdinformasjonRepository.insert(barnetrygdinformasjon2)
        barnetrygdinformasjonRepository.insert(barnetrygdinformasjon3)
        barnetrygdinformasjonRepository.insert(barnetrygdinformasjon4)

        val alle = barnetrygdinformasjonRepository.finnAlle(innlesing.id)
        assertThat(alle).hasSize(4)

        val locked1 = barnetrygdinformasjonRepository.finnNesteTilBehandling(3)
        assertThat(locked1.data).hasSize(3)
        val locked2 = barnetrygdinformasjonRepository.finnNesteTilBehandling(3)
        assertThat(locked2.data).hasSize(1)
        assertThat(locked1.lockId).isNotEqualTo(locked2.lockId)
        barnetrygdinformasjonRepository.frigi(locked1)
        val locked3 = barnetrygdinformasjonRepository.finnNesteTilBehandling(3)
        assertThat(locked3.data).hasSize(3)
        assertThat(locked3.data).containsExactlyInAnyOrderElementsOf(locked1.data)
    }

    @Test
    fun `kan upserte ved reprosessering med samme id`() {
        val innlesing = lagreFullførtInnlesing()
        val barnetrygdmottaker = lagreBarnetrygdmottaker(innlesing)
        val opprinnelig = lagBarnetrygdInformasjon(barnetrygdmottaker, innlesing)
        val reprosessert = opprinnelig.copy(
            ident = Ident("00000000003"),
            status = Barnetrygdinformasjon.Status.IKKE_SEND,
        )

        barnetrygdinformasjonRepository.insert(opprinnelig)
        barnetrygdinformasjonRepository.upsert(reprosessert)

        val hentet = barnetrygdinformasjonRepository.hent(opprinnelig.id)
        assertThat(hentet).isEqualTo(reprosessert)
    }

    private fun lagBarnetrygdInformasjon(
        barnetrygdmottaker: Barnetrygdmottaker.Mottatt,
        innlesing: BarnetrygdInnlesing
    ): Barnetrygdinformasjon {
        return Barnetrygdinformasjon(
            id = UUID.randomUUID(),
            barnetrygdmottakerId = barnetrygdmottaker.id,
            ident = Ident("00000000002"), // forskjellig fra barnetrygdmottaker, siden den kan være oppdatert
            persongrunnlag = listOf(
                PersongrunnlagMelding.Persongrunnlag(
                    omsorgsyter = "00000000002",
                    omsorgsperioder = listOf(
                        PersongrunnlagMelding.Omsorgsperiode(
                            fom = YearMonth.of(2023, 1),
                            tom = YearMonth.of(2023, 4),
                            omsorgstype = Omsorgstype.FULL_BARNETRYGD,
                            omsorgsmottaker = "10000000001",
                            kilde = Kilde.BARNETRYGD,
                            utbetalt = 2000,
                            landstilknytning = Landstilknytning.NORGE,
                            omsorgsyterHarSelvstendigRett = false,
                        )
                    ),
                    hjelpestønadsperioder = listOf(
                        PersongrunnlagMelding.Hjelpestønadperiode(
                            fom = YearMonth.of(2023, 5),
                            tom = YearMonth.of(2023, 7),
                            omsorgstype = Omsorgstype.HJELPESTØNAD_FORHØYET_SATS_3,
                            omsorgsmottaker = "10000000002",
                            kilde = Kilde.BARNETRYGD,
                        )
                    )
                )
            ),
            feilinformasjon = emptyList(),
            rådata = Rådata(listOf(RådataFraKilde(mapOf("eple" to "eple", "banan" to "banan")))),
            correlationId = barnetrygdmottaker.correlationId,
            innlesingId = innlesing.id,
            status = Barnetrygdinformasjon.Status.KLAR,
            opptjeningsAr = 2023,
        )
    }

    private fun lagreBarnetrygdmottaker(
        innlesing: BarnetrygdInnlesing,
        ident: Ident = Ident("00000000001")
    ): Barnetrygdmottaker.Mottatt {
        return barnetrygdmottakerRepository.insert(
            Barnetrygdmottaker.Transient(
                ident = ident,
                correlationId = CorrelationId.generate(),
                innlesingId = innlesing.id
            )
        )
    }

    private fun lagreFullførtInnlesing(): BarnetrygdInnlesing {
        val bestilt = innlesingRepository.bestilt(
            BarnetrygdInnlesing.Bestilt(
                id = InnlesingId.generate(),
                år = År(2023),
                forespurtTidspunkt = Instant.now()
            )
        )
        val startet = innlesingRepository.start(bestilt.startet(1))
        return innlesingRepository.fullført(startet.ferdig())
    }
}