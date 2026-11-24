package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * Consola · Incumplimientos: lo que el Agente debía hacer en su turno y no hizo.
 * <ul>
 *   <li>RELEVO: turno iniciado hace más de N minutos sin relevo registrado; N es el ajuste por base
 *       {@value #RELIEF_GRACE_SETTING} (operational_setting, {@value #DEFAULT_RELIEF_GRACE_MINUTES} por defecto).</li>
 *   <li>BITACORA: turno terminado en un Puesto con protocolo de Bitácora ACTIVO y sin ningún registro.</li>
 *   <li>CONSIGNA: consigna NO_CUMPLIDA (la marca el Agente o el cierre del turno sincronizado).</li>
 *   <li>PATRULLA: patrulla programada no ejecutada al cerrar el turno sincronizado.</li>
 *   <li>PATRULLA_INCOMPLETA: patrulla iniciada que no terminó COMPLETA: INCOMPLETA, NO_EJECUTADA o
 *       sin cerrar al terminar el turno. Al tener ejecución no genera omisión; aquí se ve igual. Sin sanción de sistema.</li>
 * </ul>
 * Relevo y Bitácora se calculan al consultar; Consigna y Patrulla ya están registradas y pueden tener sanción de sistema.
 */
@Path("/api/console/non-compliance")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class NonComplianceResource {
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    static final String RELIEF_GRACE_SETTING = "console.non_compliance.relief_grace_minutes";
    static final int DEFAULT_RELIEF_GRACE_MINUTES = 120, MAX_RELIEF_GRACE_MINUTES = 1440;
    static final int DEFAULT_DAYS = 7, MAX_DAYS = 92, LIMIT = 1000;

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;

    public record Row(String id, String kind, UUID assignmentId, UUID employeeId, String employeeName, String employeeIdentification,
                      UUID companyId, String companyName, String companyCode, String clientName, String city,
                      UUID pointId, String pointName, UUID postId, String postName,
                      Instant expectedFrom, Instant expectedTo, String detail, UUID sanctionId, String sanctionStatus) {}

    record Range(Instant start, Instant end) {}

    /** Por defecto los últimos 7 días; máximo 92 días por consulta. */
    static Range range(String from, String to, LocalDate today) {
        LocalDate end = parse(to, today);
        LocalDate start = parse(from, end.minusDays(DEFAULT_DAYS - 1L));
        if (end.isBefore(start)) throw new BadRequestException("La fecha fin no puede ser menor que la fecha inicio.");
        if (start.plusDays(MAX_DAYS).isBefore(end)) throw new BadRequestException("El período consultado no puede ser mayor a " + MAX_DAYS + " días.");
        return new Range(start.atStartOfDay(ZONE).toInstant(), end.plusDays(1).atStartOfDay(ZONE).toInstant());
    }

    static final String BASE = """
        from operational_assignment a
        join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
        join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id and ap.status in ('PUBLISHED','CLOSED')
        join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
        join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
        left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
        left join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
        """;

    static final String COLUMNS = """
        a.id, coalesce(a.actual_employee_id,a.employee_id), e.full_name, e.identification_number,
        pt.company_id, co.name, co.code, pt.client_name, pt.city, pt.id, pt.name, p.id, p.name
        """;

    static final String SQL = """
        select * from (
          select 'RELEVO:'||a.id, 'RELEVO', %1$s, sh.starts_at, sh.ends_at,
                 'No registró el relevo al iniciar el turno.', cast(null as uuid), cast(null as varchar)
          %2$s
          where a.instance_country_id=:tenant and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
            and pt.company_id in (:companies) and sh.starts_at>=:start and sh.starts_at<:end and sh.starts_at<:reliefDue
            and not exists(select 1 from operator_relief_submission r where r.instance_country_id=a.instance_country_id and r.assignment_id=a.id)
          union all
          select 'BITACORA:'||a.id, 'BITACORA', %1$s, sh.starts_at, sh.ends_at,
                 'Sin registros de bitácora en el turno · '||(select string_agg(distinct lp.code||' '||lp.name, ', ')
                    from logbook_protocol lp join logbook_protocol_post_scope s on s.protocol_id=lp.id and s.instance_country_id=lp.instance_country_id
                    where lp.instance_country_id=a.instance_country_id and lp.status='ACTIVO' and s.post_id=sh.post_id),
                 cast(null as uuid), cast(null as varchar)
          %2$s
          where a.instance_country_id=:tenant and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
            and pt.company_id in (:companies) and sh.starts_at>=:start and sh.starts_at<:end and sh.ends_at<:now
            and exists(select 1 from logbook_protocol lp join logbook_protocol_post_scope s on s.protocol_id=lp.id and s.instance_country_id=lp.instance_country_id
                       where lp.instance_country_id=a.instance_country_id and lp.status='ACTIVO' and s.post_id=sh.post_id)
            and not exists(select 1 from operator_logbook_record r where r.instance_country_id=a.instance_country_id and r.assignment_id=a.id)
          union all
          select 'CONSIGNA:'||cc.id, 'CONSIGNA', %1$s, coalesce(cc.occurred_at,cc.created_at), sh.ends_at,
                 'Consigna '||c.code||' · '||c.title||coalesce(' · '||nullif(cc.comment,''),''), sn.id, sn.status
          from consignment_compliance cc
          join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id
          join operational_assignment a on a.id=cc.assignment_id and a.instance_country_id=cc.instance_country_id
          %3$s
          left join sanction sn on sn.instance_country_id=cc.instance_country_id and sn.origin_type='SYSTEM' and sn.origin_id=cc.id
          where cc.instance_country_id=:tenant and cc.result='NO_CUMPLIDA' and pt.company_id in (:companies)
            and coalesce(cc.occurred_at,cc.created_at)>=:start and coalesce(cc.occurred_at,cc.created_at)<:end
          union all
          select 'PATRULLA:'||o.id, 'PATRULLA', %1$s, o.window_start, o.window_end,
                 'No ejecutó la patrulla "'||pd.name||'" programada en ese horario.', sn.id, sn.status
          from operator_shift_patrol_omission o
          join patrol_definition pd on pd.id=o.patrol_definition_id and pd.instance_country_id=o.instance_country_id
          join operational_assignment a on a.id=o.assignment_id and a.instance_country_id=o.instance_country_id
          %3$s
          left join sanction sn on sn.instance_country_id=o.instance_country_id and sn.origin_type='SYSTEM' and sn.origin_id=o.id
          where o.instance_country_id=:tenant and pt.company_id in (:companies) and o.window_start>=:start and o.window_start<:end
          union all
          select 'PATRULLA_INCOMPLETA:'||pe.id, 'PATRULLA_INCOMPLETA', %1$s, pe.started_at, coalesce(pe.finished_at,sh.ends_at),
                 case when pe.result='INCOMPLETA' then 'Inició la patrulla "'||coalesce(pd.name,'sin nombre')||'" y no completó todos los hitos.'
                      when pe.result='NO_EJECUTADA' then 'La patrulla "'||coalesce(pd.name,'sin nombre')||'" quedó registrada como no ejecutada.'
                      else 'Inició la patrulla "'||coalesce(pd.name,'sin nombre')||'" y no la cerró antes del fin del turno.' end,
                 cast(null as uuid), cast(null as varchar)
          from patrol_execution pe
          left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
          left join patrol_definition pd on pd.id=coalesce(pe.patrol_definition_id,pp.patrol_definition_id) and pd.instance_country_id=pe.instance_country_id
          join operational_assignment a on a.id=pe.assignment_id and a.instance_country_id=pe.instance_country_id
          %3$s
          where pe.instance_country_id=:tenant and pt.company_id in (:companies)
            and (pe.result in ('INCOMPLETA','NO_EJECUTADA') or (pe.result is null and sh.ends_at<:now))
            and pe.started_at>=:start and pe.started_at<:end
        ) x order by 16 desc limit %4$d
        """.formatted(COLUMNS, BASE, BASE.substring(BASE.indexOf("join shift_occurrence")), LIMIT);

    @GET
    @SuppressWarnings("unchecked")
    public List<Row> list(@QueryParam("from") String from, @QueryParam("to") String to) {
        Set<UUID> companies = scope.allowedCompanyIds();
        if (companies.isEmpty()) return List.of();
        Instant now = Instant.now();
        Range r = range(from, to, LocalDate.now(ZONE));
        List<Object[]> rows = em.createNativeQuery(SQL)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("start", r.start()).setParameter("end", r.end()).setParameter("now", now)
            .setParameter("reliefDue", now.minus(Duration.ofMinutes(reliefGraceMinutes())))
            .getResultList();
        List<Row> out = new ArrayList<>(rows.size());
        for (Object[] x : rows) out.add(new Row(str(x[0]), str(x[1]), uuid(x[2]), uuid(x[3]), str(x[4]), str(x[5]),
            uuid(x[6]), str(x[7]), str(x[8]), str(x[9]), str(x[10]), uuid(x[11]), str(x[12]), uuid(x[13]), str(x[14]),
            instant(x[15]), instant(x[16]), str(x[17]), uuid(x[18]), str(x[19])));
        return out;
    }

    /** Tolerancia del relevo desde la base; sin fila o con un valor fuera de 0..1440 rige el valor por defecto. */
    int reliefGraceMinutes() {
        List<?> rows = em.createNativeQuery("select setting_value from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", tenant.instanceCountryId()).setParameter("k", RELIEF_GRACE_SETTING).getResultList();
        return graceMinutes(rows.isEmpty() ? null : str(rows.getFirst()));
    }

    static int graceMinutes(String value) {
        try {
            int minutes = Integer.parseInt(value == null ? "" : value.trim());
            if (minutes >= 0 && minutes <= MAX_RELIEF_GRACE_MINUTES) return minutes;
        } catch (NumberFormatException ignored) { /* valor por defecto */ }
        return DEFAULT_RELIEF_GRACE_MINUTES;
    }

    private static LocalDate parse(String value, LocalDate fallback) {
        if (value == null || value.isBlank()) return fallback;
        try { return LocalDate.parse(value.trim()); }
        catch (DateTimeException e) { throw new BadRequestException("Fecha inválida: " + value); }
    }
    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static UUID uuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }
    private static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof Timestamp t) return t.toInstant();
        return Instant.parse(v.toString());
    }
}
