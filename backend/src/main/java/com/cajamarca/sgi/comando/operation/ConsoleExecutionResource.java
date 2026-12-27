package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.console.ConsoleCaseResource;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.visint.VisintExceptionResource;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * Consola · Consignas que no son incumplimientos ni excepciones de VISINT, para completar los estados de la pizarra de
 * Operaciones (Gestión · Cumplimiento VISINT · Cumplimiento Monitoreo):
 * <ul>
 *   <li>Relevo <b>Tardío</b> sin registro: turno que empieza en los próximos 10 minutos (T−10) sin relevo. Los relevos
 *       <b>Pendientes</b> (T−59 a T−10) no se listan en la Consola, porque con todos los agentes llenarían la bandeja: se ven
 *       en Consignas. Al llegar la hora sin relevo pasa a Incumplimientos («Tardío» hasta T+120, luego «No efectuado»).</li>
 *   <li>Relevo <b>En curso</b>: iniciado en la app del Operador y aún sin enviar, antes de la hora de inicio del turno (desde esa hora,
 *       sin envío, es «Tardío» en Incumplimientos, con el mismo código: un relevo nunca está en dos estados).</li>
 *   <li>Relevo <b>Efectuado (con obs)</b> por tardanza: enviado después de T−10 (con cobertura tardía, después de la tolerancia),
 *       con o sin revisión de VISINT. Su motivo es «Relevo Ejecutado Tardío (+Xm)» (X: minutos pasados de T−10).</li>
 *   <li>Relevo <b>Efectuado</b> sin revisión de VISINT: relevo enviado cuya evidencia VISINT no evaluó (los evaluados salen como
 *       ejecuciones o excepciones de VISINT). Con un activo dañado o no encontrado queda «Efectuado (con obs)».</li>
 *   <li>Patrulla <b>En curso</b>: ronda iniciada y sin cerrar. Bitácora <b>En curso</b>: ingreso abierto (visitante dentro);
 *       <b>Efectuado</b> cuando registró la salida.</li>
 *   <li>Ejecuciones con evidencia que VISINT aún no evalúa (<b>Pendiente</b>) o que aprobó (<b>Aprobado</b>). Las rechazadas
 *       siguen siendo excepciones de VISINT (otra fuente), así que un mismo registro o ronda no se repite.</li>
 * </ul>
 * El Cumplimiento Monitoreo solo existe cuando hay una decisión del monitorista, es decir, en las excepciones.
 */
@Path("/api/console/executions")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsoleExecutionResource {
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    /** «Relevo pendiente» de T−59 a T−10; desde T−10 sin relevo ya es «Tardío» (ver NonComplianceResource.RELIEF_LATE_FROM_MINUTES). */
    static final int ALERT_MINUTES = NonComplianceResource.RELIEF_LATE_FROM_MINUTES;

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;

    /**
     * detail: observación que escribió el Agente en la app del Operador (o null); solo informa. observationReason: motivo por el que la
     * gestión lleva «(con obs)» ({@link ConsoleStateFilter#reliefReason}), o null si no la lleva.
     */
    public record Row(String id, String type, String management, String visint, String monitoring, String title, String detail,
                      UUID companyId, String companyName, String clientName, String city, UUID pointId, String pointName,
                      UUID postId, String postName, UUID employeeId, String employeeName, Instant at, String observationReason, String code,
                      /** Solo relevos: inicio del caso (su primer paso del Historial) y su último cambio; null en el resto. */
                      Instant openedAt, Instant changedAt,
                      /** Solo patrullas: su ejecución, para mostrar en el detalle el «Registro de ejecución» de Consignas. */
                      UUID patrolExecutionId) {
        Row withTimes(Instant opened, Instant changed) {
            return new Row(id, type, management, visint, monitoring, title, detail, companyId, companyName, clientName, city, pointId,
                pointName, postId, postName, employeeId, employeeName, at, observationReason, code, opened, changed, patrolExecutionId);
        }
        Row withPatrolExecution(UUID execution) {
            return new Row(id, type, management, visint, monitoring, title, detail, companyId, companyName, clientName, city, pointId,
                pointName, postId, postName, employeeId, employeeName, at, observationReason, code, openedAt, changedAt, execution);
        }
    }

    static final String COLUMNS = "id,type,management,visint,monitoring,title,detail,company_id,company_name,client_name,city,"
        + "point_id,point_name,post_id,post_name,employee_id,employee_name,at,observation_reason";
    static final String CODE = "case type when 'Relevo' then 'REV' when 'Bitácora' then 'BIT' when 'Patrulla' then 'PAT' else 'CNS' end"
        + "||'-'||upper(left(split_part(id,':',2),8))";
    static final String RESPONSIBLE = "coalesce(nullif(employee_name,''),'Agente sin ficha')";
    static final ConsolePage.Filters.Columns FILTER_COLUMNS = new ConsolePage.Filters.Columns("company_name", "client_name", "city",
        "point_name", "post_name", RESPONSIBLE, "management",
        "concat_ws(' '," + CODE + ",title,detail,observation_reason,client_name,point_name,post_name," + RESPONSIBLE + ")");

    /** Puesto, Punto, compañía y empleado de una fila con t.point_id / t.post_id / t.employee_id (alias pt, po, co, e). */
    private static String place(String alias, String employee) {
        return " join point pt on pt.id=" + alias + ".point_id and pt.instance_country_id=" + alias + ".instance_country_id"
            + " left join post po on po.id=" + alias + ".post_id and po.instance_country_id=" + alias + ".instance_country_id"
            + " left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id"
            + " left join employee_operational_snapshot e on e.employee_id=" + employee + " and e.instance_country_id=" + alias + ".instance_country_id";
    }
    private static final String PLACE_COLUMNS = "pt.company_id, co.name company_name, pt.client_name, pt.city, pt.id point_id, pt.name point_name, po.id post_id, po.name post_name";

    /** Módulo de la ejecución, como lo muestra la Consola. */
    static final String MODULE = "case when t.execution_type in ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED','RELIEF_UNIFORM_CAPTURED') then 'Relevo' "
        + "when r.standard_target_type='PATROL_CHECKPOINT' then 'Patrulla' when r.standard_target_type='CONSIGNMENT_EVIDENCE' then 'Consigna ad hoc' "
        + "when r.standard_target_type='LOGBOOK_FIELD' then 'Bitácora' end";

    static final String UNION = """
        select 'PRE:'||a.id::text, 'Relevo', 'Tardío', cast(null as text), cast(null as text),
               'Relevo tardío · sin registro desde T−10',
               cast(null as text),
               pt.company_id, co.name, pt.client_name, pt.city, pt.id, pt.name, p.id, p.name,
               coalesce(a.actual_employee_id,a.employee_id), e.full_name, sh.starts_at, cast(null as text)
        """ + NonComplianceResource.BASE + """
         where a.instance_country_id=:tenant and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
           and pt.company_id in (:companies) and sh.starts_at>:now and sh.starts_at<=:alertEnd
        """ + NonComplianceResource.NO_RELIEF_SUBMISSION + """
           and not exists(select 1 from operator_relief_start rs where rs.instance_country_id=a.instance_country_id and rs.assignment_id=a.id)
        union all
        select 'REL:'||s.assignment_id::text, 'Relevo', 'Efectuado', cast(null as text), cast(null as text),
               case when %1$s then 'Relevo registrado tarde' else 'Relevo registrado' end,
               %7$s,
               pt.company_id, co.name, pt.client_name, pt.city, pt.id, pt.name, p.id, p.name, s.employee_id, coalesce(nullif(e4.full_name,''),s.username),
               coalesce(rv.executed_at,s.received_at), %6$s
          from operator_relief_submission s
          join relief_event rv on rv.id=s.id and rv.instance_country_id=s.instance_country_id
          join post p on p.id=rv.post_id and p.instance_country_id=s.instance_country_id
          join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
          left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
          left join employee_operational_snapshot e4 on e4.employee_id=s.employee_id and e4.instance_country_id=s.instance_country_id
         where s.instance_country_id=:tenant and pt.company_id in (:companies)
           and coalesce(rv.executed_at,s.received_at)>=:start and coalesce(rv.executed_at,s.received_at)<:end
           and not exists(select 1 from task_execution te join visual_review vr on vr.task_execution_id=te.id and vr.instance_country_id=te.instance_country_id
                          where te.instance_country_id=s.instance_country_id and te.group_id=s.id and vr.validation_type is distinct from 'UNIFORM'
                            and te.execution_type in ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED','RELIEF_UNIFORM_CAPTURED'))
           -- Lo que envió un agente cuando ese turno ya tiene el incidente de otro va en el Historial de esa fila (Incumplimientos), no en otra.
           and not exists(select 1 from operational_assignment ra
                          join shift_occurrence rsh on rsh.id=ra.shift_occurrence_id and rsh.instance_country_id=ra.instance_country_id
                          join incident_notification i on i.instance_country_id=ra.instance_country_id and i.status<>'DRAFT'
                               and i.payload_json like '%%"nonComplianceId"%%' and cast(i.payload_json as jsonb)->>'nonComplianceId'='RELEVO:'||ra.id
                               and %9$s<>'[]'::jsonb and not %9$s @> to_jsonb(cast(s.employee_id as text))
                          where ra.id=s.assignment_id and ra.instance_country_id=s.instance_country_id
                            and rsh.starts_at>=:start and rsh.starts_at<:end and rsh.starts_at<:now)
        union all
        select 'RIN:'||st.assignment_id::text, 'Relevo', 'En curso', cast(null as text), cast(null as text), 'Relevo en curso', cast(null as text),
               pt.company_id, co.name, pt.client_name, pt.city, pt.id, pt.name, p.id, p.name, st.employee_id, coalesce(nullif(e3.full_name,''),st.username), st.started_at, cast(null as text)
          from operator_relief_start st
          join shift_occurrence rsh on rsh.id=st.shift_occurrence_id and rsh.instance_country_id=st.instance_country_id
          join post p on p.id=st.post_id and p.instance_country_id=st.instance_country_id
          join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
          left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
          left join employee_operational_snapshot e3 on e3.employee_id=st.employee_id and e3.instance_country_id=st.instance_country_id
         where st.instance_country_id=:tenant and pt.company_id in (:companies) and st.started_at>=:start and st.started_at<:end
           and rsh.starts_at>:now
           and not exists(select 1 from operator_relief_submission s where s.instance_country_id=st.instance_country_id and s.assignment_id=st.assignment_id)
        union all
        select 'VOK:'||id, module, management, visint, cast(null as text), title, detail, company_id, company_name, client_name, city,
               point_id, point_name, post_id, post_name, employee_id, employee_name, at, observation_reason from (
          select r.id::text id, %2$s module,
                 case when pe.id is not null then case when pe.finished_at is null then 'En curso' when pe.result='INCOMPLETA' then 'Efectuado parcialmente' else 'Efectuado' end
                      when l.id is not null and l.status='INSIDE' then 'En curso' else 'Efectuado' end management,
                 case when bool_or(r.status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE','ERROR_FINAL')) over g then 'Pendiente' else 'Aprobado' end visint,
                 case when bool_or(r.status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE','ERROR_FINAL')) over g then 'Evidencia en espera de VISINT' else 'Evidencia aprobada por VISINT' end title,
                 nullif(concat_ws(' · ',
                   case when t.execution_type in ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED','RELIEF_UNIFORM_CAPTURED') and t.group_id is not null then %8$s end,
                   (select string_agg(distinct nullif(trim(t2.observation),''), ' · ') from task_execution t2
                     where t2.instance_country_id=t.instance_country_id and (t2.id=t.id or t2.patrol_execution_id=t.patrol_execution_id
                       or (t.group_id is not null and t2.group_id=t.group_id)))), '') detail,
                 case when t.execution_type in ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED','RELIEF_UNIFORM_CAPTURED') and t.group_id is not null then %4$s end observation_reason,
                 %3$s, t.employee_id, coalesce(nullif(e.full_name,''),t.username) employee_name, coalesce(t.executed_at,r.created_at) at,
                 bool_or(r.status='FAILED') over g has_failed,
                 row_number() over (partition by %5$s order by coalesce(t.executed_at,r.created_at) desc, r.id) rn
          from visual_review r
          join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
          left join patrol_execution pe on pe.id=t.patrol_execution_id and pe.instance_country_id=t.instance_country_id
          left join operator_logbook_record l on l.id=t.group_id and l.instance_country_id=t.instance_country_id and r.standard_target_type='LOGBOOK_FIELD'
        """.formatted(ConsoleStateFilter.lateRelief("s.id"), MODULE, PLACE_COLUMNS, ConsoleStateFilter.reliefReason("t.instance_country_id", "t.group_id"),
            VisintExceptionResource.VISITOR_GROUP, ConsoleStateFilter.reliefReason("s.instance_country_id", "s.id"),
            ConsoleStateFilter.inventoryRemarks("s.instance_country_id", "s.id"), ConsoleStateFilter.inventoryRemarks("t.instance_country_id", "t.group_id"),
            "(" + NonComplianceResource.INCIDENT_AGENTS + ")") + place("t", "t.employee_id") + """
          where r.instance_country_id=:tenant and pt.company_id in (:companies)
            and r.status in ('PASSED','QUEUED_FOR_VISINT','ERROR_RETRYABLE','ERROR_FINAL','FAILED')
            and r.validation_type is distinct from 'UNIFORM'
            and coalesce(t.executed_at,r.created_at)>=:start and coalesce(t.executed_at,r.created_at)<:end
          window g as (partition by %s)) v
        where rn=1 and not has_failed and module is not null
        union all
        select 'BIT:'||l.id::text, 'Bitácora', case when l.status='INSIDE' then 'En curso' else 'Efectuado' end, cast(null as text), cast(null as text),
               case when l.status='INSIDE' then 'Ingreso abierto' else 'Ingreso y salida registrados' end,
               nullif(trim(l.comments),''), %s, l.employee_id, coalesce(nullif(e.full_name,''),l.username), l.captured_at, cast(null as text)
          from operator_logbook_record l
        """.formatted(VisintExceptionResource.VISITOR_GROUP, PLACE_COLUMNS) + place("l", "l.employee_id") + """
         where l.instance_country_id=:tenant and pt.company_id in (:companies) and l.captured_at>=:start and l.captured_at<:end
           and not exists(select 1 from task_execution te join visual_review vr on vr.task_execution_id=te.id and vr.instance_country_id=te.instance_country_id
                          where te.instance_country_id=l.instance_country_id and te.group_id=l.id)
        union all
        select 'RON:'||pe.id::text, 'Patrulla', 'En curso', cast(null as text), cast(null as text), 'Ronda en curso',
               (select string_agg(distinct nullif(trim(te.observation),''), ' · ') from task_execution te
                 where te.instance_country_id=pe.instance_country_id and te.patrol_execution_id=pe.id),
               pt.company_id, co.name, pt.client_name, pt.city, pt.id, pt.name, p.id, p.name, pe.employee_id, coalesce(nullif(e2.full_name,''),pe.username), pe.started_at, cast(null as text)
          from patrol_execution pe
          join operational_assignment a on a.id=pe.assignment_id and a.instance_country_id=pe.instance_country_id
          join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
          join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
          join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
          left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
          left join employee_operational_snapshot e2 on e2.employee_id=pe.employee_id and e2.instance_country_id=pe.instance_country_id
         where pe.instance_country_id=:tenant and pt.company_id in (:companies) and pe.finished_at is null
           and pe.started_at>=:start and pe.started_at<:end
           and not exists(select 1 from task_execution te join visual_review vr on vr.task_execution_id=te.id and vr.instance_country_id=te.instance_country_id
                          where te.instance_country_id=pe.instance_country_id and te.patrol_execution_id=pe.id)
        """;

    /** Como la pantalla: la ejecución Efectuado va al final; dentro de cada grupo, por la fecha del hecho. */
    static final String CLOSED_LAST = "case when x.management='Efectuado' then 1 else 0 end";

    @GET @Path("/page")
    @SuppressWarnings("unchecked")
    public ConsolePage<Row> page(@QueryParam("from") String from, @QueryParam("to") String to,
                                 @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                                 @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
                                 @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
                                 @QueryParam("responsible") String responsible,
                                 @QueryParam("management") String management, @QueryParam("visintState") String visintState,
                                 @QueryParam("monitoring") String monitoring) {
        ConsolePage.checkWindow(offset, limit);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        NonComplianceResource.Range r = NonComplianceResource.range(from, to, LocalDate.now(ZONE));
        Map<String, Object> params = ConsolePage.params();
        String where = ConsolePage.Filters.of(query, company, client, city, point, post, responsible, null).where(FILTER_COLUMNS, params)
            + ConsoleStateFilter.forExecutions(management, visintState, monitoring);
        Instant now = Instant.now();
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        params.put("start", r.start()); params.put("end", r.end()); params.put("now", now);
        params.put("alertEnd", now.plus(Duration.ofMinutes(ALERT_MINUTES)));
        params.put("lateCoverageGrace", NonComplianceResource.lateCoverageGraceMinutes(em, tenant.instanceCountryId()));
        String body = " from (" + UNION + ") as x(" + COLUMNS + ") where true" + where;
        long total = ((Number) ConsolePage.bind(em.createNativeQuery("select count(*)" + body), params).getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        Map<String, Object> pageParams = new LinkedHashMap<>(params);
        pageParams.put("limit", limit); pageParams.put("offset", offset);
        List<Object[]> rows = ConsolePage.bind(em.createNativeQuery("select x.*, " + CODE + body
            + " order by " + CLOSED_LAST + ", at desc, id limit :limit offset :offset"), pageParams).getResultList();
        return new ConsolePage<>(withPatrolExecutions(withReliefTimes(rows.stream().map(ConsoleExecutionResource::row).toList(), now)), total);
    }

    /** Relevos (PRE, RIN, REL: el id lleva la asignación): «Creado» y «Actualizado» con las reglas de su Historial. */
    List<Row> withReliefTimes(List<Row> rows, Instant now) {
        List<UUID> ids = rows.stream().map(r -> reliefAssignment(r.id())).filter(Objects::nonNull).distinct().toList();
        Map<UUID, ConsoleCaseResource.ReliefTimes> times = ConsoleCaseResource.reliefTimes(em, tenant.instanceCountryId(), ids, now, ZONE);
        return rows.stream().map(r -> {
            UUID a = reliefAssignment(r.id());
            ConsoleCaseResource.ReliefTimes x = a == null ? null : times.get(a);
            return x == null ? r : r.withTimes(x.openedAt(), x.changedAt());
        }).toList();
    }

    static UUID reliefAssignment(String id) {
        if (id == null || !(id.startsWith("PRE:") || id.startsWith("RIN:") || id.startsWith("REL:"))) return null;
        return uuidAfterPrefix(id);
    }

    /** Patrullas de la página: RON lleva la ejecución en su id; VOK, la revisión de una de sus fotos. */
    @SuppressWarnings("unchecked")
    List<Row> withPatrolExecutions(List<Row> rows) {
        List<UUID> reviews = rows.stream().filter(ConsoleExecutionResource::reviewedPatrol).map(r -> uuidAfterPrefix(r.id())).filter(Objects::nonNull).toList();
        Map<UUID, UUID> executions = new HashMap<>();
        if (!reviews.isEmpty())
            for (Object[] x : (List<Object[]>) em.createNativeQuery("select v.id, t.patrol_execution_id from visual_review v "
                    + "join task_execution t on t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id "
                    + "where v.instance_country_id=:tenant and v.id in (:ids) and t.patrol_execution_id is not null")
                    .setParameter("tenant", tenant.instanceCountryId()).setParameter("ids", reviews).getResultList())
                executions.put(uuid(x[0]), uuid(x[1]));
        return rows.stream().map(r -> {
            UUID execution = r.id().startsWith("RON:") ? uuidAfterPrefix(r.id()) : reviewedPatrol(r) ? executions.get(uuidAfterPrefix(r.id())) : null;
            return execution == null ? r : r.withPatrolExecution(execution);
        }).toList();
    }
    private static boolean reviewedPatrol(Row r) { return "Patrulla".equals(r.type()) && r.id().startsWith("VOK:"); }

    private static UUID uuidAfterPrefix(String id) {
        try { return UUID.fromString(id.substring(4)); } catch (IllegalArgumentException ex) { return null; }
    }

    private static Row row(Object[] x) {
        return new Row(str(x[0]), str(x[1]), str(x[2]), str(x[3]), str(x[4]), str(x[5]), str(x[6]), uuid(x[7]), str(x[8]), str(x[9]),
            str(x[10]), uuid(x[11]), str(x[12]), uuid(x[13]), str(x[14]), uuid(x[15]), str(x[16]), instant(x[17]), str(x[18]), str(x[19]), null, null, null);
    }
    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static UUID uuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }
    private static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof Timestamp t) return t.toInstant();
        if (v instanceof OffsetDateTime o) return o.toInstant();
        return Instant.parse(v.toString());
    }
}
