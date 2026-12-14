package no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.repository

import no.nav.pensjon.opptjening.omsorgsopptjening.felles.CorrelationId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.InnlesingId
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.deserialize
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.deserializeList
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.Rådata
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.domene.kafka.messages.domene.Feilinformasjon
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.serialize
import no.nav.pensjon.opptjening.omsorgsopptjening.felles.serializeList
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Barnetrygdinformasjon
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.barnetrygd.domain.Ident
import no.nav.pensjon.opptjening.omsorgsopptjening.start.innlesning.endringshistorikk.HistorikkInnslagFactory
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Component
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration.Companion.hours
import kotlin.time.toJavaDuration

@Component
class BarnetrygdinformasjonRepository(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
    private val clock: Clock = Clock.systemUTC(),
    private val historikkInnslagFactory: HistorikkInnslagFactory,
) {

    fun insert(barnetrygdinformasjon: Barnetrygdinformasjon) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """insert into barnetrygdinformasjon(
                |id,
                |barnetrygdmottaker_id,
                |created,
                |ident,
                |persongrunnlag,
                |feilinformasjon,
                |rådata,
                |correlationId,
                |innlesingId,
                |status,
                |lockId,
                |lockTime,
                |endringshistorikk
            |) values (
                |:id,
                |:barnetrygdmottaker_id,
                |:created::timestamptz,
                |:ident,
                |to_jsonb(:persongrunnlag::jsonb),
                |to_jsonb(:feilinformasjon::jsonb),
                |to_jsonb(:rådata::jsonb),
                |:correlationId,
                |:innlesingId,
                |:status,
                |:lockId,
                |:lockTime,
                |to_jsonb(:endringshistorikk::jsonb))""".trimMargin(),
            insertParams(barnetrygdinformasjon, historikkInnslag),
        )
    }

    fun upsert(barnetrygdinformasjon: Barnetrygdinformasjon) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """insert into barnetrygdinformasjon(
                |id,
                |barnetrygdmottaker_id,
                |created,
                |ident,
                |persongrunnlag,
                |feilinformasjon,
                |rådata,
                |correlationId,
                |innlesingId,
                |status,
                |lockId,
                |lockTime,
                |endringshistorikk
            |) values (
                |:id,
                |:barnetrygdmottaker_id,
                |:created::timestamptz,
                |:ident,
                |to_jsonb(:persongrunnlag::jsonb),
                |to_jsonb(:feilinformasjon::jsonb),
                |to_jsonb(:rådata::jsonb),
                |:correlationId,
                |:innlesingId,
                |:status,
                |:lockId,
                |:lockTime,
                |to_jsonb(:endringshistorikk::jsonb))
                |on conflict (id) do update set
                |ident = excluded.ident,
                |persongrunnlag = excluded.persongrunnlag,
                |feilinformasjon = excluded.feilinformasjon,
                |rådata = excluded.rådata,
                |status = excluded.status,
                |endringshistorikk = barnetrygdinformasjon.endringshistorikk || to_jsonb(:endringshistorikk::jsonb)""".trimMargin(),
            insertParams(barnetrygdinformasjon, historikkInnslag),
        )
    }

    fun hent(id: UUID): Barnetrygdinformasjon? {
        return jdbcTemplate.queryForObject(
            """
                    select * from barnetrygdinformasjon b
                    join innlesing i on i.id = b.innlesingId::varchar
                    where b.id = :id
            """.trimIndent(),
            mapOf<String, Any>(
                "id" to id
            ),
            BarnetrygdinformasjonRowMapper()
        )
    }

    fun finnNesteTilBehandling(antall: Int): Locked {
        val lockId = UUID.randomUUID()
        val id: List<UUID> = finnNesteKlarTilBehandling(lockId, antall)
        return Locked(lockId, id.map { hent(it)!! })
    }

    fun frigi(locked: Locked) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdinformasjon set lockId = null, lockTime = null, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb) where lockId = :lockId""",
            mapOf<String, Any>(
                "lockId" to locked.lockId,
                "endringshistorikk" to historikkInnslag,
            )
        )
    }

    fun oppdaterStatus(barnetrygdinformasjon: Barnetrygdinformasjon) {
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdinformasjon set status = :status, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb) where id = :id""",
            mapOf<String, Any>(
                "status" to barnetrygdinformasjon.status.dbValue(),
                "id" to barnetrygdinformasjon.id,
                "endringshistorikk" to historikkInnslag,
            )
        )
    }


    fun finnAlle(id: InnlesingId): List<Barnetrygdinformasjon> {
        return jdbcTemplate.query(
            """select *
                | from barnetrygdinformasjon b
                | join innlesing i on i.id = b.innlesingId::varchar
                | where b.innlesingId = :id""".trimMargin(),
            mapOf<String, Any>(
                "id" to id.toUUID()
            ),
            BarnetrygdinformasjonRowMapper()
        )
    }

    fun finnMedStatus(status: Barnetrygdinformasjon.Status, innlesingId: UUID): List<Barnetrygdinformasjon> {
        return jdbcTemplate.query(
            """select *
                | from barnetrygdinformasjon b
                | join innlesing i on i.id = b.innlesingId::varchar
                | where b.status = :status
                | and b.innlesingId = :innlesingId
                | order by b.created desc""".trimMargin(),
            mapOf(
                "status" to status.dbValue(),
                "innlesingId" to innlesingId,
            ),
            BarnetrygdinformasjonRowMapper()
        )
    }

    /**
     * Utformet for å være mekanismen som tilrettelegger for at flere podder kan prosessere data i paralell.
     * "select for update skip locked" sørger for at raden som leses av en connection (pod) ikke vil plukkes opp av en
     * annen connection (pod) så lenge transaksjonen lever.
     */
    fun finnNesteKlarTilBehandling(lockId: UUID, antall: Int): List<UUID> {
        val now = Instant.now(clock).toString()
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        jdbcTemplate.update(
            """update barnetrygdinformasjon set lockId = :lockId, lockTime = :now::timestamptz, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb)
                | where id in (
                | select id 
                | from barnetrygdinformasjon
                | where status = :status
                | and lockId is null
                | order by id asc
                | fetch first :antall rows only for update skip locked)
           """.trimMargin(),
            mapOf(
                "now" to now,
                "antall" to antall,
                "lockId" to lockId,
                "status" to Barnetrygdinformasjon.Status.KLAR.dbValue(),
                "endringshistorikk" to historikkInnslag,
            ),
        )
        return jdbcTemplate.queryForList(
            """select id from barnetrygdinformasjon where lockId = :lockId""".trimMargin(),
            mapOf(
                "lockId" to lockId
            ),
            UUID::class.java
        ).filterNotNull()
    }

    fun frigiGamleLåser(): Int {
        val oneHourAgo = Instant.now(clock).minus(1.hours.toJavaDuration()).toString()
        val historikkInnslag = historikkInnslagFactory.create().tilJsonArrayString()
        return jdbcTemplate.update(
            """update barnetrygdinformasjon set lockId = null, lockTime = null, endringshistorikk = endringshistorikk || to_jsonb(:endringshistorikk::jsonb) 
            |where lockId is not null and lockTime < :oneHourAgo::timestamptz""".trimMargin(),
            mapOf<String, Any>(
                "oneHourAgo" to oneHourAgo,
                "endringshistorikk" to historikkInnslag,
            )
        )
    }

    internal class BarnetrygdinformasjonRowMapper : RowMapper<Barnetrygdinformasjon> {
        override fun mapRow(rs: ResultSet, rowNum: Int): Barnetrygdinformasjon {
            return Barnetrygdinformasjon(
                id = UUID.fromString(rs.getString("id")),
                barnetrygdmottakerId = UUID.fromString(rs.getString("barnetrygdmottaker_id")),
                created = rs.getTimestamp("created").toInstant(),
                ident = Ident(rs.getString("ident")),
                persongrunnlag = rs.getString("persongrunnlag").deserializeList(),
                feilinformasjon = rs.getString("feilinformasjon").deserializeList<Feilinformasjon>(),
                rådata = deserialize<Rådata>(rs.getString("rådata")),
                correlationId = CorrelationId.fromString(rs.getString("correlationId")),
                innlesingId = InnlesingId.fromString(rs.getString("innlesingId")),
                status = when (val value = rs.getString("status")) {
                    "Klar" -> Barnetrygdinformasjon.Status.KLAR
                    "Sendt" -> Barnetrygdinformasjon.Status.SENDT
                    "Ikke send" -> Barnetrygdinformasjon.Status.IKKE_SEND
                    else -> throw UgyldigBarnetrygdinformasjonException("Ukjent status: $value")
                },
                opptjeningsAr = rs.getInt("år"),
            )
        }
    }

    data class Locked(val lockId: UUID, val data: List<Barnetrygdinformasjon>)

    class UgyldigBarnetrygdinformasjonException(msg: String) : RuntimeException(msg)

    private fun insertParams(
        barnetrygdinformasjon: Barnetrygdinformasjon,
        historikkInnslag: String,
    ): Map<String, Any?> {
        return mapOf(
            "id" to barnetrygdinformasjon.id,
            "barnetrygdmottaker_id" to barnetrygdinformasjon.barnetrygdmottakerId,
            "created" to Instant.now().toString(),
            "ident" to barnetrygdinformasjon.ident.value,
            "persongrunnlag" to barnetrygdinformasjon.persongrunnlag.serializeList(),
            "feilinformasjon" to barnetrygdinformasjon.feilinformasjon.serializeList(),
            "rådata" to serialize(barnetrygdinformasjon.rådata),
            "correlationId" to barnetrygdinformasjon.correlationId.toUUID(),
            "innlesingId" to barnetrygdinformasjon.innlesingId.toUUID(),
            "status" to barnetrygdinformasjon.status.dbValue(),
            "lockId" to null,
            "lockTime" to null,
            "endringshistorikk" to historikkInnslag,
        )
    }
}

private fun Barnetrygdinformasjon.Status.dbValue(): String {
    return when (this) {
        Barnetrygdinformasjon.Status.KLAR -> "Klar"
        Barnetrygdinformasjon.Status.SENDT -> "Sendt"
        Barnetrygdinformasjon.Status.IKKE_SEND -> "Ikke send"
    }
}