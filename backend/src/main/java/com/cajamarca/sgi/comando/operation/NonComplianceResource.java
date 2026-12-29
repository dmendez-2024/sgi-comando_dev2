package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.console.ConsoleCaseResource;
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
 *   <li>CONSIGNA: consigna NO_CUMPLIDA (la marca el Agente o el cierre del turno sincronizado).</li>
 *   <li>PATRULLA: patrulla programada no ejecutada al cerrar el turno sincronizado.</li>
 *   <li>PATRULLA_INCOMPLETA: patrulla iniciada que no terminó COMPLETA: INCOMPLETA, NO_EJECUTADA o
 *       sin cerrar al terminar el turno. Al tener ejecución no genera omisión; aquí se ve igual. Sin sanción de sistema.</li>
 * </ul>
 * El Relevo se calcula al consultar; Consigna y Patrulla ya están registradas y pueden tener sanción de sistema.
 */
@Path("/api/console/non-compliance")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class NonComplianceResource {
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    /** Tolerancia de relevo que usan las consultas de la API de clientes. Consola y Consignas vencen el relevo a la hora de inicio (T). */
    public static final String RELIEF_GRACE_SETTING = "console.non_compliance.relief_grace_minutes";
    public static final int DEFAULT_RELIEF_GRACE_MINUTES = 120, MAX_RELIEF_GRACE_MINUTES = 1440;
    /**
     * Ventana de Monitoreo (T−10 por defecto): minutos ANTES del inicio del turno en que un relevo sin registrar genera una
     * «Alerta preventiva» ({@link #preventive}). La alerta NO suma a Incumplimientos: el relevo solo se cuenta como incumplimiento
     * cuando ya se superó la hora de inicio del turno y sigue sin registrarse («Relevo tardío»). Consignas · «Relevos vencidos» usa
     * la misma hora T; la tolerancia RELIEF_GRACE_SETTING ya no interviene en Consola ni en Consignas.
     */
    public static final String RELIEF_MONITOR_WINDOW_SETTING = "console.non_compliance.relief_monitor_window_minutes";
    public static final int DEFAULT_RELIEF_MONITOR_WINDOW_MINUTES = 10, MAX_RELIEF_MONITOR_WINDOW_MINUTES = 120;
    /**
     * Tramos del relevo en la Consola (T = inicio del turno): «Pendiente» de T−59 a T−10; «Tardío» de T−10 a T+120 (sin relevo o
     * con el relevo enviado en ese tramo); pasado T+120 sin relevo es «No efectuado». Solo cuenta como incumplimiento desde T.
     */
    public static final int RELIEF_LATE_FROM_MINUTES = 10, RELIEF_LATE_UNTIL_MINUTES = 120;
    /** Turno (alias sh) cuyo tramo «Tardío» ya terminó (T+120) respecto de {@code now}. */
    public static String reliefLateExpired(String now) {
        return "sh.starts_at+make_interval(mins=>" + RELIEF_LATE_UNTIL_MINUTES + ")<=" + now;
    }
    /**
     * Cobertura tardía: si el agente quedó asignado después del inicio del turno (se cubrió un turno en curso o el plan se
     * publicó tarde), Consola no muestra «Relevo tardío» hasta que pasen estos minutos desde esa hora. Solo Consola.
     */
    public static final String LATE_COVERAGE_GRACE_SETTING = "console.non_compliance.late_coverage_grace_minutes";
    public static final int DEFAULT_LATE_COVERAGE_GRACE_MINUTES = 60, MAX_LATE_COVERAGE_GRACE_MINUTES = 720;
    /** Hora en que el agente quedó asignado y visible: lo último entre su asignación y la primera publicación del plan. */
    public static final String ASSIGNED_SINCE = """
        greatest(coalesce(a.actual_assigned_at,a.assigned_at,sh.starts_at),
                 coalesce((select min(pub.published_at) from assignment_publication pub
                           where pub.instance_country_id=a.instance_country_id and pub.assignment_plan_id=a.assignment_plan_id),sh.starts_at))""";
    /**
     * Condición SQL de cobertura tardía para una falta que vence en {@code dueAt}: si el agente quedó asignado
     * ({@code assignedSince}) después del inicio del turno ({@code shiftStart}), la falta solo cuenta si vence después
     * de esa hora más la tolerancia (parámetro :lateCoverageGrace, en minutos). Comparte la regla con las sanciones automáticas.
     */
    public static String reachable(String assignedSince, String shiftStart, String dueAt) {
        return "(" + assignedSince + "<=" + shiftStart + " or " + dueAt + ">" + assignedSince + "+make_interval(mins=>:lateCoverageGrace))";
    }
    static final int DEFAULT_DAYS = 7, MAX_DAYS = 92, LIMIT = 1000;

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject com.cajamarca.sgi.comando.visint.VisintExceptionResource visint;

    public record Row(String id, String kind, UUID assignmentId, UUID employeeId, String employeeName, String employeeIdentification,
                      UUID companyId, String companyName, String companyCode, String clientName, String city,
                      UUID pointId, String pointName, UUID postId, String postName,
                      Instant expectedFrom, Instant expectedTo, String detail, UUID sanctionId, String sanctionStatus,
                      /** Título y etiqueta según el estado actual del turno (el relevo tardío no se muestra como «no registrado»). */
                      String title, String label, boolean shiftClosed,
                      /**
                       * Solo relevos: cuándo empezó el caso (inicio de «Pendiente», o la asignación si fue después) y su último cambio
                       * de tramo que ya ocurrió; los mismos que el Historial del caso (ConsoleCaseResource.reliefStages).
                       */
                      Instant openedAt, Instant changedAt,
                      /** Solo relevos de un turno reasignado: las faltas ya gestionadas de los otros agentes de ese turno, que comparten esta fila. */
                      List<PreviousCase> previous,
                      /** Solo relevo registrado tarde: motivo de «(con obs)» (la tardanza y los activos dañados o no encontrados). */
                      String observationReason,
                      /** Solo en la página: incidente más reciente emitido desde el incumplimiento (null si no tiene). */
                      LinkedIncident incident,
                      /** Relevo registrado tarde con fotos observadas por VISINT: es un solo caso, y se muestra con esa excepción. null en lo demás. */
                      com.cajamarca.sgi.comando.visint.VisintExceptionResource.ExceptionRow visint) {
        Row withTimes(Instant opened, Instant changed, String reason) {
            return new Row(id, kind, assignmentId, employeeId, employeeName, employeeIdentification, companyId, companyName, companyCode,
                clientName, city, pointId, pointName, postId, postName, expectedFrom, expectedTo, detail, sanctionId, sanctionStatus,
                title, label, shiftClosed, opened, changed, previous, reason, incident, visint);
        }
        Row withIncident(LinkedIncident linked) {
            return new Row(id, kind, assignmentId, employeeId, employeeName, employeeIdentification, companyId, companyName, companyCode,
                clientName, city, pointId, pointName, postId, postName, expectedFrom, expectedTo, detail, sanctionId, sanctionStatus,
                title, label, shiftClosed, openedAt, changedAt, previous, observationReason, linked, visint);
        }
        Row withVisint(com.cajamarca.sgi.comando.visint.VisintExceptionResource.ExceptionRow found) {
            return new Row(id, kind, assignmentId, employeeId, employeeName, employeeIdentification, companyId, companyName, companyCode,
                clientName, city, pointId, pointName, postId, postName, expectedFrom, expectedTo, detail, sanctionId, sanctionStatus,
                title, label, shiftClosed, openedAt, changedAt, previous, observationReason, incident, found);
        }
    }

    /** Falta ya gestionada de otro agente en el mismo turno: a quién se notificó y con qué incidente. */
    public record PreviousCase(String incidentId, String code, String employeeName) {}

    record Range(Instant start, Instant end) {}

    /** Por defecto los últimos 7 días; máximo 92 días por consulta. */
    static Range range(String from, String to, LocalDate today) {
        if (com.cajamarca.sgi.comando.common.CountryDayRange.isInstant(from) && com.cajamarca.sgi.comando.common.CountryDayRange.isInstant(to)) {
            var w = com.cajamarca.sgi.comando.common.CountryDayRange.instants(from, to);
            return new Range(w.start(), w.end());
        }
        LocalDate end = parse(to, today);
        LocalDate start = parse(from, end.minusDays(DEFAULT_DAYS - 1L));
        if (end.isBefore(start)) throw new BadRequestException("La fecha fin no puede ser menor que la fecha inicio.");
        if (start.plusDays(MAX_DAYS).isBefore(end)) throw new BadRequestException("El período consultado no puede ser mayor a " + MAX_DAYS + " días.");
        return new Range(start.atStartOfDay(ZONE).toInstant(), end.plusDays(1).atStartOfDay(ZONE).toInstant());
    }

    /** Asignación con su turno, plan publicado, Puesto, Punto, compañía y empleado (alias a, sh, ap, p, pt, co, e). */
    public static final String BASE = """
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

    /**
     * Relevo no registrado (sobre {@link #BASE}): turno con agente que empezó en [:start,:end) y antes de :reliefDue
     * (ahora menos la tolerancia) sin RELIEF_SUBMITTED de la asignación. Un relevo solo iniciado sigue sin registrar.
     * Si el turno cerró antes de que el agente quedara asignado (el plan se publicó después), no es falta: nunca tuvo
     * el turno en el teléfono. Consignas · "Relevos vencidos" cuenta con esta misma condición.
     */
    /**
     * Relevo que acredita la cobertura de la asignación {@code a}: el registrado por el agente efectivo (el reemplazo si lo hay).
     * Un relevo de otro agente no cierra el caso. Lo comparten Incumplimientos, Relevos vencidos, Coberturas pendientes,
     * Reasignaciones activas y Alertas críticas, igual que Asignaciones.
     */
    public static final String RELIEF_BY_EFFECTIVE_AGENT = "select 1 from operator_relief_submission r where r.instance_country_id=a.instance_country_id"
        + " and r.assignment_id=a.id and r.employee_id=coalesce(a.actual_employee_id,a.employee_id)";
    /** Un relevo registrado (a las 06:55, por ejemplo) cierra tanto la alerta preventiva como el posible vencimiento. */
    static final String NO_RELIEF_SUBMISSION = " and not exists(" + RELIEF_BY_EFFECTIVE_AGENT + ")";

    /** Cerrada y sin ningún hito registrado: distingue una omisión de una ejecución parcial sin reescribir su id histórico. */
    public static final String OMITTED_PATROL_EXECUTION = """
        pe.finished_at is not null and pd.schedule_type='PROGRAMMED' and pe.result in ('INCOMPLETA','NO_EJECUTADA')
        and not exists(select 1 from patrol_checkpoint_execution pce
            where pce.instance_country_id=pe.instance_country_id and pce.patrol_execution_id=pe.id)
        and not exists(select 1 from task_execution te
            where te.instance_country_id=pe.instance_country_id and te.patrol_execution_id=pe.id
              and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED')
        """;

    public static final String UNREGISTERED_RELIEF_WHERE = """
          where a.instance_country_id=:tenant and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
            and pt.company_id in (:companies) and sh.starts_at>=:start and sh.starts_at<:end and sh.starts_at<:reliefDue
            and sh.ends_at>(""" + ASSIGNED_SINCE + ")"
        + NO_RELIEF_SUBMISSION;

    /**
     * rl.sent_at: hora de envío del relevo del agente efectivo (la del evento en el teléfono o, si no la trae, la de recepción),
     * la misma que usa «Relevo tardío» en la pizarra; null si no hay relevo. Se busca una sola vez por asignación.
     */
    static final String RELIEF_SENT_LATERAL = "left join lateral (select min(coalesce(rv.executed_at,r.received_at)) as sent_at"
        + " from operator_relief_submission r left join relief_event rv on rv.id=r.id and rv.instance_country_id=r.instance_country_id"
        + " where r.instance_country_id=a.instance_country_id and r.assignment_id=a.id"
        + " and r.employee_id=coalesce(a.actual_employee_id,a.employee_id)) rl on true";
    /** Hora límite del relevo: el inicio del turno o, con cobertura tardía, la asignación más la tolerancia. */
    static final String RELIEF_DEADLINE = "(case when " + ASSIGNED_SINCE + ">sh.starts_at then " + ASSIGNED_SINCE
        + "+make_interval(mins=>:lateCoverageGrace) else sh.starts_at end)";
    /**
     * Relevo que no llegó a tiempo: sin envío o enviado después de la hora límite. Un incumplimiento ya vencido no desaparece
     * porque el agente registre el relevo después: queda como «Relevo registrado tarde» y la cifra de la Consola nunca baja.
     */
    static final String LATE_OR_MISSING_RELIEF_WHERE = UNREGISTERED_RELIEF_WHERE.replace(NO_RELIEF_SUBMISSION, "")
        + " and (rl.sent_at is null or rl.sent_at>" + RELIEF_DEADLINE + ")";

    /** Agente que tiene hoy el turno. */
    private static final String CURRENT_AGENT = "coalesce(a.actual_employee_id,a.employee_id)";
    /**
     * El incidente ({@code ids}: sus colaboradores, un arreglo jsonb) es del agente que tiene hoy el turno. No lo es si nombra a otro
     * y al actual lo asignaron con el turno ya empezado: entonces la falta notificada es del anterior.
     */
    static String aboutCurrentAgent(String ids) {
        return "(" + ids + "='[]'::jsonb or " + ids + " @> to_jsonb(cast(" + CURRENT_AGENT + " as text)) or " + ASSIGNED_SINCE + "<=sh.starts_at)";
    }
    /** Colaboradores del incidente {@code i}; arreglo vacío si no los trae. */
    public static final String INCIDENT_AGENTS = "case when jsonb_typeof(cast(i.payload_json as jsonb)->'collaboratorIds')='array'"
        + " then cast(i.payload_json as jsonb)->'collaboratorIds' else '[]'::jsonb end";
    /**
     * Incidentes ya emitidos (no borrador) desde los relevos, agrupados una sola vez por asignación; de cada caso, el más reciente.
     * Un relevo tiene un caso por agente que falló: «RELEVO:asignación» el primero y «RELEVO:asignación:agente» los siguientes.
     */
    private static final String RELIEF_INCIDENTS = """
        left join (select split_part(q.nc,':',2) as assignment, jsonb_agg(jsonb_build_object('nc',q.nc,'id',q.id,'code',q.code,'codes',q.codes,'ids',q.ids,'at',q.created_at)) as items
            from (select distinct on (cast(i.payload_json as jsonb)->>'nonComplianceId') cast(i.payload_json as jsonb)->>'nonComplianceId' as nc, i.id, i.code, i.created_at,
                         string_agg(i.code,' ') over (partition by cast(i.payload_json as jsonb)->>'nonComplianceId') as codes,
                         """ + INCIDENT_AGENTS + """
         as ids
                    from incident_notification i
                   where i.instance_country_id=:tenant and i.status<>'DRAFT' and i.payload_json like '%"nonComplianceId"%'
                   order by cast(i.payload_json as jsonb)->>'nonComplianceId', i.updated_at desc) q
           where q.nc like 'RELEVO:%'
           group by 1) ri on ri.assignment=cast(a.id as text)
        """;
    /** Incidente {@code x} del agente actual, o de su propio caso «RELEVO:asignación:agente» aunque en el formulario pusieran a otro. */
    private static final String CASE_OF_CURRENT_AGENT = "(" + aboutCurrentAgent("(x->'ids')") + " or x->>'nc'='RELEVO:'||a.id||':'||" + CURRENT_AGENT + ")";
    /** Agente notificado en el incidente {@code x}. */
    private static final String NOTIFIED_AGENT = "case when x->'ids'->>0 ~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$' then cast(x->'ids'->>0 as uuid) end";
    /**
     * Faltas de cada relevo: una por incidente emitido y, si el agente actual también falló y ningún incidente es suyo, la de su
     * falta. {@code managed}: solo queda por su incidente y se muestra a nombre del agente notificado.
     */
    private static final String RELIEF_CASES = """
          select it.nc, it.code, it.agent, me.full_name, me.identification_number, not (rf.own and it.mine) as managed,
                 (select min(coalesce(rv.executed_at,r.received_at)) from operator_relief_submission r
                    left join relief_event rv on rv.id=r.id and rv.instance_country_id=r.instance_country_id
                   where r.instance_country_id=a.instance_country_id and r.assignment_id=a.id and r.employee_id=it.agent) as sent_at, it.at
            from (select x->>'nc' as nc, x->>'code' as code, cast(x->>'at' as timestamptz) as at,
                         """ + NOTIFIED_AGENT + " as agent, " + CASE_OF_CURRENT_AGENT + """
         as mine
                    from jsonb_array_elements(ri.items) x) it
            left join employee_operational_snapshot me on me.instance_country_id=a.instance_country_id and me.employee_id=it.agent
          union all
          select 'RELEVO:'||a.id||case when exists(select 1 from jsonb_array_elements(ri.items) x where x->>'nc'='RELEVO:'||a.id)
                   then ':'||""" + CURRENT_AGENT + """
         else '' end, null, null, null, null, false, null, null
           where rf.own and not exists(select 1 from jsonb_array_elements(ri.items) x where """ + CASE_OF_CURRENT_AGENT + """
        )
        """;
    /** Todas las faltas del turno (alias gi), una por agente: solo para las reincidencias, donde cada una es de quien la cometió. */
    private static final String EVERY_RELIEF_CASE = " cross join lateral (" + RELIEF_CASES + ") gi ";
    /**
     * La bandeja muestra una sola fila por turno (alias gi), que se actualiza: la falta de quien lo tiene hoy o, si no falló, la última
     * gestionada. Las demás van en {@link #PREVIOUS_CASES} y en el Historial.
     */
    private static final String CURRENT_RELIEF_CASE = " cross join lateral (select * from (" + RELIEF_CASES + ") c order by c.managed, c.at desc nulls first, c.nc desc fetch first row only) gi ";
    /** Faltas ya gestionadas del mismo turno que no son la de la fila, de la más antigua a la más reciente (JSON); null si no hay. */
    private static final String PREVIOUS_CASES = "(select cast(jsonb_agg(jsonb_build_object('id',x->>'id','code',x->>'code','codes',x->>'codes','agent',coalesce(nullif(me.full_name,''),'Agente sin ficha')) order by cast(x->>'at' as timestamptz), x->>'nc') as text)"
        + " from jsonb_array_elements(ri.items) x left join employee_operational_snapshot me on me.instance_country_id=a.instance_country_id and me.employee_id=" + NOTIFIED_AGENT
        + " where x->>'nc'<>gi.nc)";
    /** Etiqueta del relevo que solo sigue en la lista porque ya se gestionó con un incidente. */
    static final String MANAGED_LABEL = "Gestionado con incidente";
    /** Turnos que la Consola evalúa: de sus compañías, ya empezados y dentro del período. */
    private static final String RELIEF_SCOPE = "where a.instance_country_id=:tenant and pt.company_id in (:companies)"
        + " and sh.starts_at>=:start and sh.starts_at<:end and sh.starts_at<:reliefDue";
    /**
     * {@code rf.own}: el relevo es falta del agente que tiene hoy el turno (la regla de siempre, con la tolerancia de cobertura
     * tardía). Lo ya gestionado con un incidente sigue en la lista ({@link #RELIEF_CASES}): no desaparece porque se reasigne el turno.
     */
    private static final String RELIEF_FAULT_LATERAL = " cross join lateral (select " + LATE_OR_MISSING_RELIEF_WHERE.strip().substring("where ".length())
        + " and (" + ASSIGNED_SINCE + "<=sh.starts_at or " + ASSIGNED_SINCE + "<:lateCoverageDue) as own) rf ";
    /** {@code own} en la falta del agente actual; {@code managed} en el caso que queda por su incidente. */
    private static String fault(String own, String managed) { return "case when gi.managed then " + managed + " else " + own + " end"; }
    private static final String RELIEF_COLUMNS = COLUMNS.replace("coalesce(a.actual_employee_id,a.employee_id), e.full_name, e.identification_number",
        fault("coalesce(a.actual_employee_id,a.employee_id)", "gi.agent") + ", " + fault("e.full_name", "gi.full_name") + ", "
            + fault("e.identification_number", "gi.identification_number"));
    /** El mismo agente notificado sí envió su relevo a tiempo (por ejemplo, el teléfono lo sincronizó después de emitido el incidente). */
    private static final String MANAGED_ON_TIME = "(gi.sent_at is not null and (gi.sent_at<=sh.starts_at or a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id)=gi.agent))";
    static final String MANAGED_ON_TIME_TITLE = "Relevo registrado a tiempo";
    private static final String MANAGED_TITLE = "case when " + MANAGED_ON_TIME + " then '" + MANAGED_ON_TIME_TITLE + "' when gi.sent_at is not null then 'Relevo registrado tarde' when sh.ends_at<=:now or "
        + reliefLateExpired(":now") + " then 'Relevo no realizado' else 'Relevo no registrado' end";
    private static final String MANAGED_DETAIL = "case when " + MANAGED_ON_TIME + " then 'Registró el relevo a las '||to_char(gi.sent_at at time zone 'America/Guayaquil','HH24:MI')"
        + "||', a tiempo. Tiene emitido el incidente '||gi.code||'.' else case when gi.sent_at is not null"
        + " then 'Registró el relevo a las '||to_char(gi.sent_at at time zone 'America/Guayaquil','HH24:MI')||', después de la hora límite.'"
        + " else 'No se registró el relevo al iniciar el turno.' end||' Gestionado con el incidente '||gi.code"
        + "||case when a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id)<>gi.agent"
        + " then '; después el turno se asignó a '||coalesce(nullif(e.full_name,''),'otro agente') else '' end||'.' end";

    /**
     * Turno de una falta ({@code fault}: su tabla) sobre la asignación {@code a}: como {@link #BASE}, pero {@code e} es quien la
     * cometió, no quien tiene hoy el turno (pudieron reasignarlo después).
     */
    public static String faultBase(String fault) {
        return BASE.substring(BASE.indexOf("join shift_occurrence")).replace("e.employee_id=" + CURRENT_AGENT, "e.employee_id=" + fault + ".employee_id");
    }
    private static String faultColumns(String fault) { return COLUMNS.replace(CURRENT_AGENT, fault + ".employee_id"); }
    /** La falta ya tiene un incidente emitido: sigue en la lista aunque después reasignen el turno. */
    public static String hasIncident(String kind, String id) {
        return "exists(select 1 from incident_notification i where i.instance_country_id=a.instance_country_id and i.status<>'DRAFT'"
            + " and i.payload_json like '%\"nonComplianceId\"%' and cast(i.payload_json as jsonb)->>'nonComplianceId'='" + kind + ":'||" + id + ")";
    }

    /* Sin relevo registrado en el turno, la patrulla y la consigna no se listan: lo único que se penaliza y se muestra es el relevo. */
    private static String sql(String cases) { return """
        select * from (
          select gi.nc, 'RELEVO', %14$s, sh.starts_at, sh.ends_at,
                 case when gi.managed then %15$s
                      when %12$s is not null then 'Registró el relevo a las '||to_char(%12$s at time zone 'America/Guayaquil','HH24:MI')||', después de la hora límite.'
                      when %6$s>sh.starts_at then 'Asignado a las '||to_char(%6$s at time zone 'America/Guayaquil','HH24:MI')||' con el turno en curso y no registró el relevo.'
                      else 'No se registró el relevo al iniciar el turno.' end, cast(null as uuid), cast(null as varchar),
                 case when gi.managed then %19$s when %12$s is not null then 'Relevo registrado tarde' when %6$s>sh.starts_at then 'Asignación tardía' when sh.ends_at<=:now or %10$s then 'Relevo no realizado' else 'Relevo no registrado' end,
                 case when gi.managed then '%16$s' when %12$s is not null then 'Registrado tarde' when %6$s>sh.starts_at then 'Asignado fuera de hora' when sh.ends_at<=:now then 'Cerró sin relevo' when %10$s then 'Puesto sin cobertura' else 'Sigue sin registro' end,
                 (sh.ends_at<=:now), %26$s
          %2$s
          %13$s
          %17$s
          %18$s
          union all
          select 'CONSIGNA:'||cc.id, 'CONSIGNA', %1$s, coalesce(cc.occurred_at,cc.created_at), sh.ends_at,
                 'Consigna '||c.code||' · '||c.title||coalesce(' · '||nullif(cc.comment,''),''), sn.id, sn.status,
                 'Consigna no cumplida', 'Consigna no cumplida', (sh.ends_at<=:now), null
          from consignment_compliance cc
          join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id
          join operational_assignment a on a.id=cc.assignment_id and a.instance_country_id=cc.instance_country_id
          %3$s
          left join sanction sn on sn.instance_country_id=cc.instance_country_id and sn.origin_type='SYSTEM' and sn.origin_id=cc.id
          where cc.instance_country_id=:tenant and cc.result='NO_CUMPLIDA' and pt.company_id in (:companies)
            and (%7$s or %24$s)
            and exists(select 1 from operator_relief_submission rs where rs.instance_country_id=a.instance_country_id and rs.assignment_id=a.id)
            and coalesce(cc.occurred_at,cc.created_at)>=:start and coalesce(cc.occurred_at,cc.created_at)<:end
          union all
          select 'PATRULLA:'||o.id, 'PATRULLA', %20$s, o.window_start, o.window_end,
                 'No ejecutó la patrulla "'||pd.name||'" programada en ese horario.', sn.id, sn.status,
                 'Patrulla omitida', 'Patrulla omitida', (o.window_end<=:now), null
          from operator_shift_patrol_omission o
          join patrol_definition pd on pd.id=o.patrol_definition_id and pd.instance_country_id=o.instance_country_id
          join operational_assignment a on a.id=o.assignment_id and a.instance_country_id=o.instance_country_id
          %21$s
          left join sanction sn on sn.instance_country_id=o.instance_country_id and sn.origin_type='SYSTEM' and sn.origin_id=o.id
          where o.instance_country_id=:tenant and pt.company_id in (:companies) and o.window_start>=:start and o.window_start<:end
            and (%8$s or %25$s)
            and exists(select 1 from operator_relief_submission rs where rs.instance_country_id=a.instance_country_id and rs.assignment_id=a.id)
          union all
          select 'PATRULLA_INCOMPLETA:'||pe.id, 'PATRULLA_INCOMPLETA', %22$s, pe.started_at, coalesce(pe.finished_at,sh.ends_at),
                 case when %9$s then 'Inició la patrulla "'||coalesce(pd.name,'sin nombre')||'" y la cerró sin registrar ningún hito.'
                      when pe.result='INCOMPLETA' then 'Inició la patrulla "'||coalesce(pd.name,'sin nombre')||'" y no completó todos los hitos.'
                      when pe.result='NO_EJECUTADA' then 'La patrulla "'||coalesce(pd.name,'sin nombre')||'" quedó registrada como no ejecutada.'
                      else 'Inició la patrulla "'||coalesce(pd.name,'sin nombre')||'" y no la cerró antes del fin del turno.' end,
                 cast(null as uuid), cast(null as varchar),
                 case when %9$s then 'Patrulla omitida' else 'Patrulla incompleta' end,
                 case when %9$s then 'Patrulla omitida' else 'Patrulla incompleta' end,
                 (coalesce(pe.finished_at,sh.ends_at)<=:now), null
          from patrol_execution pe
          left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
          left join patrol_definition pd on pd.id=coalesce(pe.patrol_definition_id,pp.patrol_definition_id) and pd.instance_country_id=pe.instance_country_id
          join operational_assignment a on a.id=pe.assignment_id and a.instance_country_id=pe.instance_country_id
          %23$s
          where pe.instance_country_id=:tenant and pt.company_id in (:companies)
            and (pe.result in ('INCOMPLETA','NO_EJECUTADA') or (pe.result is null and sh.ends_at<:now))
            and pe.started_at>=:start and pe.started_at<:end
            and exists(select 1 from operator_relief_submission rs where rs.instance_country_id=a.instance_country_id and rs.assignment_id=a.id)
        ) x order by 16 desc limit %4$d
        """.formatted(faultColumns("cc"), BASE, faultBase("cc"), LIMIT, UNREGISTERED_RELIEF_WHERE, ASSIGNED_SINCE,
            reachable(ASSIGNED_SINCE, "sh.starts_at", "sh.ends_at"), reachable(ASSIGNED_SINCE, "sh.starts_at", "o.window_end"), OMITTED_PATROL_EXECUTION, reliefLateExpired(":now"),
            "", "rl.sent_at", RELIEF_SENT_LATERAL, RELIEF_COLUMNS, MANAGED_DETAIL, MANAGED_LABEL, RELIEF_FAULT_LATERAL + RELIEF_INCIDENTS + cases, RELIEF_SCOPE, MANAGED_TITLE,
            faultColumns("o"), faultBase("o"), faultColumns("pe"), faultBase("pe"), hasIncident("CONSIGNA", "cc.id"), hasIncident("PATRULLA", "o.id"), PREVIOUS_CASES); }
    static final String SQL = sql(CURRENT_RELIEF_CASE);

    /**
     * Columnas de la unión (SQL). Título y etiqueta dicen lo mismo con otras palabras: turno en curso sin relevo =
     * «Relevo no registrado» / «Sigue sin registro»; turno cerrado sin relevo = «Relevo no realizado» / «Cerró sin
     * relevo»; asignado después de la hora y sin relevo = «Asignación tardía» / «Asignado fuera de hora». «Registrado
     * tarde» solo aparece cuando el relevo sí existe.
     */
    static final String PAGE_COLUMNS = "id,kind,assignment_id,employee_id,employee_name,employee_identification,company_id,company_name,"
        + "company_code,client_name,city,point_id,point_name,post_id,post_name,expected_from,expected_to,detail,sanction_id,sanction_status,"
        + "title,label,shift_closed,previous";
    /** Código como lo arma la pantalla (NON_COMPLIANCE en ConsolaMonitor.tsx), para la búsqueda de texto. */
    static final String KIND_CODE = "case kind when 'RELEVO' then 'REV' when 'CONSIGNA' then 'CNS' when 'PATRULLA' then 'PAT' else 'PTI' end";
    static final String RESPONSIBLE = "coalesce(nullif(employee_name,''),'Agente sin ficha')";
    /**
     * Estado que pinta la bandeja: Confirmada si el incidente más reciente dejó de ser borrador; si no hay incidente,
     * o el más reciente sigue en borrador, Pendiente. El filtro compara contra esto, no contra un texto fijo.
     */
    static final String CONSOLE_STATUS = "case when coalesce(lk.last_status,'DRAFT')<>'DRAFT' then 'CONFIRMED' else 'PENDING' end";
    /**
     * Incidentes emitidos desde cada incumplimiento, agrupados una sola vez por consulta (antes eran subconsultas por fila que
     * releían el JSON de todas las notificaciones). Solo entra al FROM cuando el filtro usa alguna de sus columnas (alias lk).
     * El predicado LIKE y la expresión coinciden con el índice ix_incident_notification_non_compliance (V232).
     */
    static final String LINKS = " left join (select cast(i.payload_json as jsonb)->>'nonComplianceId' as nc_id,"
        + " (array_agg(i.status order by i.updated_at desc))[1] as last_status,"
        + " string_agg(i.code,' ') filter (where i.status<>'DRAFT') as codes,"
        + " coalesce(bool_or(i.status<>'DRAFT'),false) as handled,"
        // Sanción vigente del incidente más reciente (el mismo que da last_status), como el enlace de la pantalla.
        + " (array_agg(exists(select 1 from sanction s where s.instance_country_id=i.instance_country_id and s.origin_type='INCIDENT'"
        + " and s.origin_id=i.id and s.status not in " + ConsoleStateFilter.DEAD_SANCTION + ") order by i.updated_at desc))[1] as live_sanction"
        + " from incident_notification i where i.instance_country_id=:tenant and i.payload_json like '%\"nonComplianceId\"%'"
        + " group by 1) lk on lk.nc_id=x.id";
    /** Código del incidente emitido desde el incumplimiento: se busca por él y se llega al caso original, que ya no tiene fila aparte. */
    static final String LINKED_INCIDENT_CODE = "coalesce(lk.codes,'')";
    /** Los casos de los agentes anteriores del turno: por su nombre o su incidente se llega a la fila, que muestra al agente actual. */
    private static final String PREVIOUS_TEXT = "(select string_agg((v->>'codes')||' '||(v->>'agent'),' ') from jsonb_array_elements(cast(x.previous as jsonb)) v)";
    /** Unión de los tipos sin el orden ni el tope del listado. El título y la etiqueta ya vienen calculados. */
    public static final String UNION = union(SQL);
    /** Igual, con una fila por cada agente que falló en el turno: las reincidencias cuentan la falta de cada uno. */
    static final String UNION_BY_AGENT = union(sql(EVERY_RELIEF_CASE));
    private static String union(String sql) {
        return sql.substring(sql.indexOf("select * from (") + "select * from (".length(), sql.lastIndexOf(") x order by")).stripTrailing();
    }

    /**
     * Página de Incumplimientos con el total real (sin el tope de 1000 del listado). Ordena como la pantalla, para que pueda
     * mezclarse con las demás fuentes en "Todos": primero los pendientes y al final los ya gestionados; dentro de cada grupo,
     * por la fecha del hecho (inicio del turno o de la ventana esperada).
     */
    @GET @Path("/page")
    @SuppressWarnings("unchecked")
    public ConsolePage<Row> page(@QueryParam("from") String from, @QueryParam("to") String to,
                                 @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                                 @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
                                 @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
                                 @QueryParam("responsible") String responsible, @QueryParam("status") String status,
                                 @QueryParam("unhandled") String unhandled,
                                 @QueryParam("management") String management, @QueryParam("visintState") String visintState,
                                 @QueryParam("monitoring") String monitoring, @QueryParam("withoutPendingVisint") String withoutPendingVisint,
                                 @QueryParam("withoutVisintCase") String withoutVisintCase) {
        ConsolePage.checkWindow(offset, limit);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        Range r = range(from, to, LocalDate.now(ZONE));
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        Map<String, Object> params = ConsolePage.params();
        String where = ConsolePage.Filters.of(query, company, client, city, point, post, responsible, status).where(FILTER_COLUMNS, params);
        // Atención requerida solo cuenta los incumplimientos que aún requieren acción: los ya gestionados con un incidente que dejó de ser borrador quedan fuera.
        if ("true".equalsIgnoreCase(unhandled)) where += HANDLED_EXCLUSION;
        // Atención requerida (QA08): la patrulla que además tiene su excepción VISINT pendiente ya cuenta como VISINT; aquí no se repite.
        if ("true".equalsIgnoreCase(withoutPendingVisint)) where += " and not (" + PENDING_VISINT_OVERLAP + ") and not (" + IN_VISINT_ATTENTION + ")";
        // Bandeja: el relevo tardío con fotos observadas es una sola fila, la de VISINT, con los dos motivos y una sola decisión.
        if ("true".equalsIgnoreCase(withoutVisintCase)) where += " and not (" + IN_VISINT_ROW + ")";
        where += states(management, visintState, monitoring);
        Instant now = Instant.now();
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        params.put("start", r.start()); params.put("end", r.end()); params.put("now", now);
        params.put("reliefDue", now); // solo cuenta lo que ya superó la hora de inicio; antes es alerta preventiva
        int lateGrace = lateCoverageGraceMinutes();
        params.put("lateCoverageDue", now.minus(Duration.ofMinutes(lateGrace))); params.put("lateCoverageGrace", lateGrace);
        String source = " from (" + UNION + ") as x(" + PAGE_COLUMNS + ")", filtered = " where true" + where;
        long total = ((Number) ConsolePage.bind(em.createNativeQuery("select count(*)" + source
            + (where.contains("lk.") ? LINKS : "") + (where.contains("vc.") ? VISINT_CASE : "") + filtered), params).getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        Map<String, Object> pageParams = new LinkedHashMap<>(params);
        pageParams.put("limit", limit); pageParams.put("offset", offset);
        // La página siempre une LINKS y VISINT_CASE: el orden necesita saber si el caso ya está cerrado.
        List<Object[]> rows = ConsolePage.bind(em.createNativeQuery("select x.*" + source + LINKS + VISINT_CASE + filtered
            + " order by " + CLOSED_LAST + ", expected_from desc, id limit :limit offset :offset"), pageParams).getResultList();
        List<Row> found = withReliefTimes(rows.stream().map(NonComplianceResource::row).toList(), now);
        // El incidente de cada fila viaja con ella: la pantalla ya no lo pide aparte con los ids en la dirección (el firewall la bloqueaba).
        Map<String, LinkedIncident> incidents = IncidentNotificationResource.nonComplianceIncidents(em, tenant.instanceCountryId(), companies,
            scope.username(), found.stream().map(Row::id).toList());
        return new ConsolePage<>(withVisintCases(found.stream().map(x -> x.withIncident(incidents.get(x.id()))).toList()), total);
    }

    static final String LATE_TITLE = "Relevo registrado tarde";
    private static final String IS_LATE_RELIEF = "x.kind='RELEVO' and x.title='" + LATE_TITLE + "'";
    /**
     * Caso VISINT (alias vc) que reúne las fotos rechazadas del mismo relevo que la fila x, registrado tarde por ese agente: la fecha de su
     * fila en Excepciones VISINT, su estado, sanción y códigos. vc en null si no es un relevo tardío o si VISINT no observó ninguna.
     * Se llega a las fotos por el envío del relevo (group_id = id del envío), que tiene índice; assignment_id no lo tiene.
     */
    static final String VISINT_CASE = " left join lateral (select r.reviewed_at, " + com.cajamarca.sgi.comando.visint.VisintExceptionResource.CONSOLE_STATUS + " as case_status,"
        + " bool_or(" + com.cajamarca.sgi.comando.visint.VisintExceptionResource.HAS_LIVE_SANCTION + ") over (partition by " + com.cajamarca.sgi.comando.visint.VisintExceptionResource.VISITOR_GROUP + ") as has_sanction, " + com.cajamarca.sgi.comando.visint.VisintExceptionResource.GROUP_CODES + " as codes,"
        + " string_agg(r.id::text,',') over (partition by " + com.cajamarca.sgi.comando.visint.VisintExceptionResource.VISITOR_GROUP + ") as group_ids"
        + " from visual_review r join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id"
        + " where " + IS_LATE_RELIEF + " and r.instance_country_id=:tenant and r.status='FAILED' and t.group_id in (select rs.id from operator_relief_submission rs"
        + " where rs.instance_country_id=:tenant and rs.assignment_id=x.assignment_id)"
        + " and " + com.cajamarca.sgi.comando.visint.VisintExceptionResource.IS_RELIEF + " and t.assignment_id=x.assignment_id and t.employee_id=x.employee_id " + com.cajamarca.sgi.comando.visint.VisintExceptionResource.EXCEPTION_FILTERS
        + " order by case when r.monitor_decision is null then 0 else 1 end, r.reviewed_at desc, r.id limit 1) vc on true";
    /** El relevo tardío ya está en la bandeja, en el mismo período, dentro de la fila de su excepción VISINT. */
    static final String IN_VISINT_ROW = "vc.reviewed_at is not null and vc.reviewed_at>=:start and vc.reviewed_at<:end";
    /** Atención: ya se cuenta como VISINT pendiente o ya se cerró. Si no cumple y falta emitir su incidente, la tardanza sigue contando aquí. */
    static final String IN_VISINT_ATTENTION = "vc.case_status is not null and vc.case_status<>'APPROVED'";
    /** Estado que pinta la fila: el del incumplimiento o, si es un solo caso con sus fotos observadas, el de los dos (ExceptionRow.withLate). */
    static final String CASE_STATUS = "case when vc.case_status is null then " + CONSOLE_STATUS + " when vc.case_status='PENDING' then 'PENDING'"
        + " when coalesce(lk.last_status,'DRAFT')<>'DRAFT' then 'CONFIRMED' else vc.case_status end";
    /** Como la pantalla: el caso cerrado va al final. Usa LINKS y VISINT_CASE. */
    static final String CLOSED_LAST = "case when " + CASE_STATUS + " in ('DISCARDED','CONFIRMED') then 1 else 0 end";

    /** Filtros de la página: usa LINKS (lk) y VISINT_CASE (vc). */
    static final ConsolePage.Filters.Columns FILTER_COLUMNS = new ConsolePage.Filters.Columns("company_name", "client_name", "city",
        "point_name", "post_name", RESPONSIBLE, CASE_STATUS,
        "concat_ws(' '," + KIND_CODE + "||'-'||upper(left(split_part(id,':',2),8)), title, label"
            + ",client_name,point_name,post_name," + RESPONSIBLE + ",detail," + LINKED_INCIDENT_CODE
            + "," + PREVIOUS_TEXT + ",vc.codes," + com.cajamarca.sgi.comando.visint.VisintExceptionResource.LINKED_INCIDENT_CODE.replace("x.group_ids", "coalesce(vc.group_ids,'')") + ")");

    /** Filtro por estados: el del incumplimiento y, en el relevo tardío con fotos observadas, el de una excepción VISINT, que es como se muestra. */
    private static String states(String management, String visintState, String monitoring) {
        String own = ConsoleStateFilter.forNonCompliance(management, visintState, monitoring);
        if (own.isEmpty()) return "";
        String merged = ConsoleStateFilter.forVisint(management, visintState, monitoring).replace("x.console_status", "(" + CASE_STATUS + ")")
            .replace("x.has_sanction", "(coalesce(vc.has_sanction,false) or coalesce(lk.live_sanction,false))").replace("x.has_observation", "true").replace("x.management", "'Efectuado'");
        return " and ((vc.case_status is null" + own + ") or (vc.case_status is not null" + merged + "))";
    }

    static final String HANDLED_EXCLUSION = " and not coalesce(lk.handled,false)";

    /**
     * QA08 · un mismo hecho una sola vez en Atención requerida: incumplimiento de patrulla cuya misma patrulla tiene además una
     * excepción VISINT pendiente de decisión. Esa obligación ya cuenta en Atención como VISINT pendiente, así que la parte de
     * incumplimientos de Atención (total y detalle) la excluye. «Pendiente» es el criterio del caso VISINT (VisintExceptionResource):
     * revisión FAILED sin decisión del monitorista y no reemplazada por una captura posterior del mismo hito.
     */
    static final String PENDING_VISINT_OVERLAP = """
         x.id like 'PATRULLA_INCOMPLETA:%' and exists (
           select 1 from visual_review vr join task_execution vt on vt.id=vr.task_execution_id and vt.instance_country_id=vr.instance_country_id
           where vr.instance_country_id=:tenant and vt.patrol_execution_id=cast(split_part(x.id,':',2) as uuid)
             and vr.status='FAILED' and vr.monitor_decision is null
             and not exists (select 1 from task_execution t3 where t3.instance_country_id=vt.instance_country_id
               and t3.patrol_execution_id=vt.patrol_execution_id and t3.target_id=vt.target_id and t3.capture_no>vt.capture_no))""";

    /** Tope de alertas preventivas devueltas (una por relevo próximo sin registrar). */
    static final int PREVENTIVE_LIMIT = 200;

    /**
     * Alertas preventivas de relevo: turnos con Agente que empiezan dentro de la ventana de Monitoreo (T−10 por defecto) y aún no
     * tienen relevo registrado. No son incumplimientos y no suman a ese total: al llegar la hora de inicio sin relevo pasan a
     * «Relevo tardío»; si el relevo se registra antes, la alerta desaparece sin dejar vencimiento.
     */
    @GET @Path("/preventive")
    @SuppressWarnings("unchecked")
    public ConsolePage<Row> preventive() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        Instant now = Instant.now();
        List<Object[]> rows = em.createNativeQuery("select 'RELEVO:'||a.id, 'RELEVO', " + COLUMNS.replaceAll("\\s+", " ")
                + ", sh.starts_at, sh.ends_at, 'Alerta preventiva: el turno empieza a las '||to_char(sh.starts_at at time zone 'America/Guayaquil','HH24:MI')"
                + "||' y aún no se registra el relevo.', cast(null as uuid), cast(null as varchar), "
                + "'Relevo tardío', 'Sin registro desde T−10', false, cast(null as text) "
                + BASE + " where a.instance_country_id=:tenant and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null"
                + " and pt.company_id in (:companies) and sh.starts_at>:now and sh.starts_at<=:windowEnd"
                + NO_RELIEF_SUBMISSION
                + " order by sh.starts_at, a.id limit " + PREVENTIVE_LIMIT)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("now", now).setParameter("windowEnd", now.plus(Duration.ofMinutes(reliefMonitorWindowMinutes())))
            .getResultList();
        List<Row> out = withReliefTimes(rows.stream().map(NonComplianceResource::row).toList(), now);
        return new ConsolePage<>(out, out.size());
    }

    /** Solo el total de alertas preventivas (tope {@link #PREVENTIVE_LIMIT}): la tarjeta no necesita las filas. Mismo criterio que {@link #preventive()}. */
    @GET @Path("/preventive/count")
    public Map<String, Long> preventiveCount() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return Map.of("total", 0L);
        Instant now = Instant.now();
        long total = ((Number) em.createNativeQuery("select count(*) from (select 1 " + BASE
                + " where a.instance_country_id=:tenant and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null"
                + " and pt.company_id in (:companies) and sh.starts_at>:now and sh.starts_at<=:windowEnd"
                + NO_RELIEF_SUBMISSION + " limit " + PREVENTIVE_LIMIT + ") t")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("now", now).setParameter("windowEnd", now.plus(Duration.ofMinutes(reliefMonitorWindowMinutes())))
            .getSingleResult()).longValue();
        return Map.of("total", total);
    }

    private static Row row(Object[] x) {
        return new Row(str(x[0]), str(x[1]), uuid(x[2]), uuid(x[3]), str(x[4]), str(x[5]),
            uuid(x[6]), str(x[7]), str(x[8]), str(x[9]), str(x[10]), uuid(x[11]), str(x[12]), uuid(x[13]), str(x[14]),
            instant(x[15]), instant(x[16]), str(x[17]), uuid(x[18]), str(x[19]),
            str(x[20]), str(x[21]), bool(x[22]), null, null, previous(str(x[23])), null, null, null);
    }
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    private static List<PreviousCase> previous(String json) {
        if (json == null) return List.of();
        List<PreviousCase> out = new ArrayList<>();
        try {
            for (var x : JSON.readTree(json)) out.add(new PreviousCase(x.path("id").asText(), x.path("code").asText(), x.path("agent").asText()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
        return out;
    }

    /** Pone a cada relevo la hora en que empezó y la de su último cambio de tramo, con las reglas del Historial del caso. */
    List<Row> withReliefTimes(List<Row> rows, Instant now) {
        Map<String, ConsoleCaseResource.ReliefTimes> times = ConsoleCaseResource.reliefTimesByAgent(em, tenant.instanceCountryId(),
            rows.stream().filter(r -> "RELEVO".equals(r.kind()) && r.assignmentId() != null).toList(), now, ZONE);
        return rows.stream().map(r -> {
            ConsoleCaseResource.ReliefTimes x = times.get(r.id());
            return x == null ? r : r.withTimes(x.openedAt(), x.changedAt(),
                MANAGED_ON_TIME_TITLE.equals(r.title()) ? null : x.observationReason());
        }).toList();
    }

    @GET
    @SuppressWarnings("unchecked")
    public List<Row> list(@QueryParam("from") String from, @QueryParam("to") String to) {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        Instant now = Instant.now();
        Range r = range(from, to, LocalDate.now(ZONE));
        List<Object[]> rows = em.createNativeQuery(SQL)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("start", r.start()).setParameter("end", r.end()).setParameter("now", now)
            .setParameter("reliefDue", now)
            .setParameter("lateCoverageDue", now.minus(Duration.ofMinutes(lateCoverageGraceMinutes())))
            .setParameter("lateCoverageGrace", lateCoverageGraceMinutes())
            .getResultList();
        List<Row> out = new ArrayList<>(rows.size());
        for (Object[] x : rows) out.add(row(x));
        return withVisintCases(withReliefTimes(out, now));
    }

    /** Pone a cada relevo registrado tarde la excepción VISINT del mismo relevo, si la hay: la pantalla los muestra como un solo caso. */
    private List<Row> withVisintCases(List<Row> rows) {
        List<UUID> late = rows.stream().filter(r -> "RELEVO".equals(r.kind()) && LATE_TITLE.equals(r.title())).map(Row::assignmentId).toList();
        if (late.isEmpty() || visint == null) return rows;
        Map<String, com.cajamarca.sgi.comando.visint.VisintExceptionResource.ExceptionRow> cases = visint.lateReliefCases(late);
        return rows.stream().map(r -> cases.containsKey(r.id()) ? r.withVisint(cases.get(r.id())) : r).toList();
    }

    /** Relevo registrado tarde, para mostrarlo dentro de la excepción VISINT del mismo relevo. {@code incident}: el emitido desde el incumplimiento. */
    public record LateRelief(String caseId, String code, UUID assignmentId, UUID employeeId, Instant expectedFrom, Instant expectedTo, String detail,
                             List<PreviousCase> previous, LinkedIncident incident) {}

    /** Rama de relevos de {@link #SQL} sin el corte por período: el que la usa indica las asignaciones. */
    private static final String RELIEF_BRANCH = SQL.substring(SQL.indexOf("select gi.nc"), SQL.lastIndexOf("union all", SQL.indexOf("select 'CONSIGNA:'")))
        .replace(" and sh.starts_at>=:start and sh.starts_at<:end", "").stripTrailing();
    /**
     * Relevos registrados tarde de las asignaciones {@code assignments} (subconsulta o parámetro), con las mismas reglas que la bandeja:
     * uno por turno. handled y live_sanction: su incidente más reciente ya se emitió y tiene sanción vigente; texts: por lo que se busca.
     * Parámetros: tenant, companies y los de {@link #lateReliefParams}.
     */
    public static String lateReliefs(String assignments) {
        return "select x.id, x.assignment_id, x.employee_id, x.expected_from, x.expected_to, x.detail, x.previous,"
            + " coalesce(lk.last_status,'DRAFT')<>'DRAFT' as handled, coalesce(lk.live_sanction,false) as live_sanction,"
            + " concat_ws(' ', 'REV-'||upper(left(split_part(x.id,':',2),8)), x.title, x.label, x.detail, " + LINKED_INCIDENT_CODE + ", " + PREVIOUS_TEXT + ") as texts"
            + " from (" + RELIEF_BRANCH + " and a.id in (" + assignments + ")) as x(" + PAGE_COLUMNS + ")" + LINKS + " where x.title='" + LATE_TITLE + "'";
    }
    public static Map<String, Object> lateReliefParams(EntityManager em, UUID tenant, Instant now) {
        int grace = lateCoverageGraceMinutes(em, tenant);
        return Map.of("now", now, "reliefDue", now, "lateCoverageDue", now.minus(Duration.ofMinutes(grace)), "lateCoverageGrace", grace);
    }
    @SuppressWarnings("unchecked")
    public static List<LateRelief> lateReliefs(EntityManager em, UUID tenant, Set<UUID> companies, String username, Collection<UUID> assignments) {
        List<UUID> ids = assignments.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty() || companies.isEmpty()) return List.of();
        Map<String, Object> params = new LinkedHashMap<>(lateReliefParams(em, tenant, Instant.now()));
        params.put("tenant", tenant); params.put("companies", companies); params.put("assignments", ids);
        List<Object[]> rows = ConsolePage.bind(em.createNativeQuery(lateReliefs(":assignments")), params).getResultList();
        Map<String, LinkedIncident> incidents = rows.isEmpty() ? Map.of()
            : IncidentNotificationResource.nonComplianceIncidents(em, tenant, companies, username, rows.stream().map(r -> str(r[0])).toList());
        return rows.stream().map(r -> new LateRelief(str(r[0]), "REV-" + str(r[0]).split(":")[1].substring(0, 8).toUpperCase(Locale.ROOT), uuid(r[1]), uuid(r[2]),
            instant(r[3]), instant(r[4]), str(r[5]), previous(str(r[6])), incidents.get(str(r[0])))).toList();
    }

    /** Ventana de Monitoreo desde la base; sin fila o fuera de 0..120 rige el valor por defecto (10). */
    int reliefMonitorWindowMinutes() {
        List<?> rows = em.createNativeQuery("select setting_value from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", tenant.instanceCountryId()).setParameter("k", RELIEF_MONITOR_WINDOW_SETTING).getResultList();
        return monitorWindowMinutes(rows.isEmpty() ? null : str(rows.getFirst()));
    }

    static int monitorWindowMinutes(String value) {
        try {
            int minutes = Integer.parseInt(value == null ? "" : value.trim());
            if (minutes >= 0 && minutes <= MAX_RELIEF_MONITOR_WINDOW_MINUTES) return minutes;
        } catch (NumberFormatException ignored) { /* valor por defecto */ }
        return DEFAULT_RELIEF_MONITOR_WINDOW_MINUTES;
    }

    /** Tolerancia de cobertura tardía desde la base; sin fila o fuera de 0..720 rige el valor por defecto (60). */
    int lateCoverageGraceMinutes() {
        return lateCoverageGraceMinutes(em, tenant.instanceCountryId());
    }

    /** Tolerancia de cobertura tardía del país dado; la comparten las sanciones automáticas (SystemSanctionDetector). */
    public static int lateCoverageGraceMinutes(EntityManager em, UUID instanceCountryId) {
        List<?> rows = em.createNativeQuery("select setting_value from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", instanceCountryId).setParameter("k", LATE_COVERAGE_GRACE_SETTING).getResultList();
        return lateCoverageGraceMinutes(rows.isEmpty() ? null : str(rows.getFirst()));
    }

    static int lateCoverageGraceMinutes(String value) {
        try {
            int minutes = Integer.parseInt(value == null ? "" : value.trim());
            if (minutes >= 0 && minutes <= MAX_LATE_COVERAGE_GRACE_MINUTES) return minutes;
        } catch (NumberFormatException ignored) { /* valor por defecto */ }
        return DEFAULT_LATE_COVERAGE_GRACE_MINUTES;
    }

    /** Tolerancia del relevo desde la base; sin fila o con un valor fuera de 0..1440 rige el valor por defecto. */
    int reliefGraceMinutes() {
        return reliefGraceMinutes(em, tenant.instanceCountryId());
    }

    /** Tolerancia del relevo del país dado; la comparte Consignas para contar los relevos vencidos. */
    public static int reliefGraceMinutes(EntityManager em, UUID instanceCountryId) {
        List<?> rows = em.createNativeQuery("select setting_value from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", instanceCountryId).setParameter("k", RELIEF_GRACE_SETTING).getResultList();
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
    /** Postgres devuelve el booleano como Boolean; otros drivers como 't'/'f'. */
    private static boolean bool(Object v) { return v instanceof Boolean b ? b : "t".equalsIgnoreCase(str(v)) || "true".equalsIgnoreCase(str(v)); }
    private static UUID uuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }
    private static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof Timestamp t) return t.toInstant();
        return Instant.parse(v.toString());
    }
}
