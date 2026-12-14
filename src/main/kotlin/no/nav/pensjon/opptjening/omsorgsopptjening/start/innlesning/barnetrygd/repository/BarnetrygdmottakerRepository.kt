package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository

import no.nav.pensjon.opptjening.omsorgsopptjening.felles.CorrelationId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.InnlesingId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.deserializeList
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.serialize
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.serializeList
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.BarnetrygdEndring
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdmottaker
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Ident
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Personidentifikator
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.endringshistorikk.HistorikkInnslagFactory
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.PersonSerialization.toJson
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository.PersonSerialization.toPerson
import org.jetbrains.annotations.TestOnly
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Component
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.time.Duration.Companion.hours
import kotlin.time.toJavaDuration

@Component
class BarnetrygdmottakerRepository(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
    private val clock: Clock = Clock.systemUTC(),
    private val historikkInnslagFactory: HistorikkInnslagFactory,
) {
    @TestOnly
    //TODO ikke bruk denne
    fun insert(barnetrygdmottaker: Barnetrygdmottaker.Transient): Barnetrygdmottaker.Mottatt {
        return insertBatch(listOf(barnetrygdmottaker))
            .let { finnAlle(barnetrygdmottaker.innlesingId).single { it.ident == barnetrygdmottaker.ident } }
    }

    fun insertBatch(barnetrygdmottaker: List<Barnetrygdmottaker.Transient>) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.batchUpdate(
            """insert into barnetrygdmottaker (ident, correlation_id, innlesing_id, status_type, karantene_til, statushistorikk, endringshistorikk)
             | values (:ident, :correlation_id, :innlesing_id, :status_type, :karantene_til::timestamptz, to_jsonb(:statushistorikk::jsonb), to_jsonb(:endringshistorikk::jsonb))""".trimMargin(),
            barnetrygdmottaker
                .map {
                    mapOf(
                        "ident" to it.ident.value,
                        "correlation_id" to it.correlationId.toString(),
                        "innlesing_id" to it.innlesingId.toString(),
                        "status_type" to it.status.toDB(),
                        "karantene_til" to when (val s = it.status) {
                            is Barnetrygdmottaker.Status.Retry -> s.karanteneTil.toString()
                            else -> null
                        },
                        "statushistorikk" to it.statushistorikk.serializeList(),
                        "endringshistorikk" to historikkInnslag,
                    )
                }.toTypedArray()
        )
    }


    fun updateStatus(barnetrygdmottaker: Barnetrygdmottaker.Mottatt) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdmottaker 
                |set statushistorikk = to_jsonb(:statushistorikk::jsonb) ,
                | status_type = :status_type,
                | karantene_til = :karantene_til::timestamptz,
                | endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb)
                | where id = :id""".trimMargin(),
            MapSqlParameterSource(
                mapOf<String, Any?>(
                    "id" to barnetrygdmottaker.id,
                    "status_type" to barnetrygdmottaker.status.toDB(),
                    "karantene_til" to when (val s = barnetrygdmottaker.status) {
                        is Barnetrygdmottaker.Status.Retry -> s.karanteneTil.toString()
                        else -> null
                    },
                    "statushistorikk" to barnetrygdmottaker.statushistorikk.serializeList(),
                    "endringshistorikk" to historikkInnslag,
                ),
            ),
        )
    }

    fun updatePersonIdent(barnetrygdmottaker: Barnetrygdmottaker.Mottatt) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdmottaker set 
            | personid_gjeldende = :personid_gjeldende,
            | personid_historikk = :personid_historikk::jsonb,
            | endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb)
            | where id = :id""".trimMargin(),
            MapSqlParameterSource(
                mapOf<String, Any?>(
                    "id" to barnetrygdmottaker.id,
                    "personid_gjeldende" to barnetrygdmottaker.personId?.fnr?.value,
                    "personid_historikk" to barnetrygdmottaker.personId?.toJson(),
                    "endringshistorikk" to historikkInnslag,
                )
            )
        )
    }

    fun finnNesteTilBehandling(innlesingId: InnlesingId, antall: Int): Locked {
        val lockId = UUID.randomUUID()
        val id: List<UUID> =
            finnNesteKlarTilBehandling(lockId, innlesingId, antall).ifEmpty {
                finnNesteForRetry(lockId, innlesingId, antall).ifEmpty {
                    finnNesteRestart(lockId, innlesingId, antall)
                }
            }
        return Locked(lockId, id.map { find(it)!! })
    }

    fun frigi(locked: Locked) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdmottaker set lockId = null, lockTime = null, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb) where lockId = :lockId""",
            mapOf<String, Any>(
                "lockId" to locked.lockId,
                "endringshistorikk" to historikkInnslag,
            )
        )
    }

    fun find(id: UUID): Barnetrygdmottaker.Mottatt? {
        return jdbcTemplate.query(
            """select b.*, i.id as innlesing_id, i.år
                | from barnetrygdmottaker b
                | join innlesing i on i.id = b.innlesing_id
                | where b.id = :id""".trimMargin(),
            mapOf<String, Any>(
                "id" to id
            ),
            BarnetrygdmottakerRowMapper()
        ).singleOrNull()
    }

    fun finnAlle(id: InnlesingId): List<Barnetrygdmottaker.Mottatt> {
        return jdbcTemplate.query(
            """select b.*, i.id as innlesing_id, i.år
                | from barnetrygdmottaker b
                | join innlesing i on i.id = b.innlesing_id
                | where i.id = :id""".trimMargin(),
            mapOf<String, Any>(
                "id" to id.toString()
            ),
            BarnetrygdmottakerRowMapper()
        )
    }

    fun finnFeilede(innlesingId: InnlesingId): List<Barnetrygdmottaker.Mottatt> {
        return jdbcTemplate.query(
            """select b.*, i.id as innlesing_id, i.år
                | from barnetrygdmottaker b
                | join innlesing i on i.id = b.innlesing_id
                | where i.id = :innlesingId
                | and b.status_type = 'Feilet'""".trimMargin(),
            mapOf<String, Any>(
                "innlesingId" to innlesingId.toString()
            ),
            BarnetrygdmottakerRowMapper()
        )
    }

    /**
     * Utformet for å være mekanismen som tilrettelegger for at flere podder kan prosessere data i paralell.
     * "select for update skip locked" sørger for at raden som leses av en connection (pod) ikke vil plukkes opp av en
     * annen connection (pod) så lenge transaksjonen lever.
     */
    fun finnNesteKlarTilBehandling(lockId: UUID, innlesingId: InnlesingId, antall: Int): List<UUID> {
        val now = Instant.now(clock).toString()
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdmottaker set lockId = :lockId, lockTime = :now::timestamptz, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb)
                | where id in (
                | select id 
                | from barnetrygdmottaker
                | where status_type = 'Klar'
                | and innlesing_id = :innlesingId
                | and lockId is null
                | order by id asc
                | fetch first :antall rows only for update skip locked)
           """.trimMargin(),
            mapOf(
                "now" to now,
                "innlesingId" to innlesingId.toUUID().toString(),
                "antall" to antall,
                "lockId" to lockId,
                "endringshistorikk" to historikkInnslag,
            ),
        )

        return jdbcTemplate.queryForList(
            """select id from barnetrygdmottaker where lockId = :lockId""".trimMargin(),
            mapOf(
                "lockId" to lockId
            ),
            UUID::class.java
        ).filterNotNull()
    }

    fun finnNesteForRetry(lockId: UUID, innlesingId: InnlesingId, antall: Int): List<UUID> {
        val now = Instant.now(clock).toString()
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdmottaker
               |set lockId = :lockId, lockTime = :now::timestamptz, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb)
               |where id in (
               |select id
               | from barnetrygdmottaker
               | where status_type = 'Retry'
               |and karantene_til < (:now)::timestamptz
               | and karantene_til is not null
               | and innlesing_id = :innlesingId
               | and lockId is null
               | order by karantene_til asc
               | fetch first :antall rows only for update skip locked)
           """.trimMargin(),
            mapOf(
                "now" to now,
                "innlesingId" to innlesingId.toUUID().toString(),
                "antall" to antall,
                "lockId" to lockId,
                "endringshistorikk" to historikkInnslag,
            ),
        )
        return jdbcTemplate.queryForList(
            """select id from barnetrygdmottaker where lockId = :lockId""",
            mapOf(
                "lockId" to lockId,
            ),
            UUID::class.java
        ).filterNotNull()
    }

    // Restart-rader plukkes ikke hvis tilknyttet barnetrygdinformasjon er i send-løypa (KLAR) eller allerede låst.
    fun finnNesteRestart(lockId: UUID, innlesingId: InnlesingId, antall: Int): List<UUID> {
        val now = Instant.now(clock).toString()
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdmottaker set lockId = :lockId, lockTime = :now::timestamptz, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb)
                | where id in (
                | select b.id
                | from barnetrygdmottaker b
                | where b.status_type = 'Restart'
                | and b.innlesing_id = :innlesingId
                | and b.lockId is null
                | and not exists (
                |   select 1
                |   from barnetrygdinformasjon bi
                |   where bi.barnetrygdmottaker_id = b.id
                |   and (bi.lockId is not null or bi.status = 'Klar')
                | )
                | order by b.id asc
                | fetch first :antall rows only for update skip locked)
            """.trimMargin(),
            mapOf(
                "now" to now,
                "innlesingId" to innlesingId.toUUID().toString(),
                "antall" to antall,
                "lockId" to lockId,
                "endringshistorikk" to historikkInnslag,
            ),
        )

        return jdbcTemplate.queryForList(
            """select id from barnetrygdmottaker where lockId = :lockId""".trimMargin(),
            mapOf(
                "lockId" to lockId
            ),
            UUID::class.java
        ).filterNotNull()
    }

    fun finnAntallMottakereMedStatusForInnlesing(
        kclass: KClass<*>,
        innlesingId: InnlesingId
    ): Long {
        val name = kclass.simpleName!!
        return jdbcTemplate.queryForObject(
            """select count(*) 
             | from barnetrygdmottaker b
             | join innlesing i on i.id = b.innlesing_id
             | where i.id = :innlesingId 
             | and b.status_type = :status""".trimMargin(),
            mapOf(
                "innlesingId" to innlesingId.toString(),
                "status" to name,
            ),
            Long::class.java,
        )!!
    }

    fun finnAntallMottakereMedStatus(kclass: KClass<*>): Long {
        val name = kclass.simpleName!!
        return jdbcTemplate.queryForObject(
            """select count(*) 
                |from barnetrygdmottaker b, innlesing i
                |where b.innlesing_id = i.id 
                |and b.status_type = :status""".trimMargin(),
            mapOf(
                "now" to Instant.now(clock).toString(),
                "status" to name
            ),
            Long::class.java,
        )!!
    }

    fun oppdaterFeiledeRaderTilKlar(innlesingId: UUID): Int {
        val nyStatus = serialize(Barnetrygdmottaker.Status.Klar())
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        return jdbcTemplate.update(
            //language=postgres-psql
            """
            update barnetrygdmottaker 
             set statushistorikk = statushistorikk || (:nyStatus::jsonb),
             status_type = 'Klar',
             endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb)
             where innlesing_id = :innlesingId and status_type = 'Feilet'
        """.trimIndent(),
            mapOf<String, Any>(
               "nyStatus" to nyStatus,
               "innlesingId" to innlesingId.toString(),
               "endringshistorikk" to historikkInnslag,
            )
        )
    }

    fun frigiGamleLåser(): Int {
        val oneHourAgo = Instant.now(clock).minus(1.hours.toJavaDuration()).toString()
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        return jdbcTemplate.update(
            """update barnetrygdmottaker set lockId = null, lockTime = null, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb)
               |where lockId is not null and lockTime < :oneHourAgo::timestamptz""".trimMargin(),
            mapOf<String, Any>(
               "oneHourAgo" to oneHourAgo,
               "endringshistorikk" to historikkInnslag,
            )
        )
    }

    fun lagre(barnetrygdEndring: List<BarnetrygdEndring>) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.batchUpdate(
            """insert into barnetrygd_endring (ident, vedtakstidspunkt, endringstidspunkt, sekvensnummer, opprettet, endringshistorikk)
             | values (:ident, :vedtakstidspunkt::timestamp, :endringstidspunkt, :sekvensnummer, :opprettet::timestamptz, to_jsonb(:endringshistorikk::jsonb))
             | on conflict (sekvensnummer) do nothing""".trimMargin(),
            barnetrygdEndring
               .map {
                    mapOf(
                        "ident" to it.ident.value,
                        "vedtakstidspunkt" to it.vedtakstidspunkt,
                        "endringstidspunkt" to it.endringstidspunkt,
                        "sekvensnummer" to it.sekvensnummer,
                        "opprettet" to Instant.now(clock).toString(),
                        "endringshistorikk" to historikkInnslag,
                    )
                }.toTypedArray()
        )
    }

    fun hentBarnetrygdEndring(ident: Personidentifikator): List<BarnetrygdEndring> {
        return jdbcTemplate.query(
            """select * from barnetrygd_endring where ident = :ident""",
            MapSqlParameterSource(mapOf("ident" to ident.value)),
            BarnetrygEndringRowMapper()
        )
    }

    internal class BarnetrygdmottakerRowMapper :
        RowMapper<Barnetrygdmottaker.Mottatt> {
        override fun mapRow(rs: ResultSet, rowNum: Int): Barnetrygdmottaker.Mottatt {
            return Barnetrygdmottaker.Mottatt(
                id = UUID.fromString(rs.getString("id")),
                opprettet = rs.getTimestamp("opprettet").toInstant(),
                ident = Ident(rs.getString("ident")),
                år = rs.getInt("år"),
                correlationId = CorrelationId.fromString(rs.getString("correlation_id")),
                statushistorikk = rs.getString("statushistorikk").deserializeList(),
                innlesingId = InnlesingId.fromString(rs.getString("innlesing_id")),
                personId = rs.getString("personid_historikk")?.toPerson(),
            )
        }
    }

    private fun Barnetrygdmottaker.Status.toDB(): String {
        return when (this) {
            is Barnetrygdmottaker.Status.Feilet -> "Feilet"
            is Barnetrygdmottaker.Status.Ferdig -> "Ferdig"
            is Barnetrygdmottaker.Status.Klar -> "Klar"
            is Barnetrygdmottaker.Status.Restart -> "Restart"
            is Barnetrygdmottaker.Status.Retry -> "Retry"
            is Barnetrygdmottaker.Status.Avsluttet -> "Avsluttet"
            is Barnetrygdmottaker.Status.Stoppet -> "Stoppet"
        }
    }

    data class Locked(val lockId: UUID, val data: List<Barnetrygdmottaker.Mottatt>)

    internal class BarnetrygEndringRowMapper :
        RowMapper<BarnetrygdEndring> {
        override fun mapRow(rs: ResultSet, rowNum: Int): BarnetrygdEndring {
            return BarnetrygdEndring(
                id = rs.getLong("id"),
                ident = rs.getString("ident").let { Personidentifikator.krev(it) },
                vedtakstidspunkt = rs.getTimestamp("vedtakstidspunkt").toLocalDateTime(),
                endringstidspunkt = rs.getDate("endringstidspunkt").toLocalDate(),
                sekvensnummer = rs.getLong("sekvensnummer"),
                opprettet = rs.getTimestamp("opprettet").toInstant(),
            )
        }
    }
}