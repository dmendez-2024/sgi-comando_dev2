package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.execution.TaskExecution;
import com.cajamarca.sgi.comando.operation.ConsolePage;
import com.cajamarca.sgi.comando.operation.OperationResource;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.jboss.logging.Logger;

import java.time.*;
import java.util.*;

/**
 * Consola · Excepciones VISINT: ejecuciones (patrulla, consigna, bitácora, relevo) que VISINT evaluó como
 * "no cumple" el umbral de coincidencia (visual_review FAILED). El monitorista las revisa y deja su decisión;
 * el veredicto de VISINT no se modifica.
 */
@Path("/api/visint/exceptions")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class VisintExceptionResource {
    private static final Logger LOG = Logger.getLogger(VisintExceptionResource.class);
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    static final String[] REVIEWER_ROLES = {"MONITOR", "COORDINADOR_COMPANIA", "ASISTENTE_COORDINACION"};

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject SecurityIdentity identity;
    @Inject OperationResource operation;
    @Inject com.cajamarca.sgi.comando.settings.VisintMatchSettings matchSettings;

    public record ExceptionRow(UUID reviewId, UUID executionId, String module, String validationType, String groupName, String taskName,
                               String employeeName, Instant executedAt, Instant reviewedAt, UUID companyId, String companyName, String companyCode,
                               String clientName, String city, String pointName, String postName, String findings, String reasonCode,
                               Double matchScore, double matchThreshold, boolean simulated, String status, String monitorDecision,
                               String monitorComment, String monitorBy, Instant monitorAt,
                               UUID pointId, UUID postId, UUID employeeId,
                               /** Bitácora: documentos rechazados del mismo registro del visitante (una sola excepción por ingreso). */
                               List<String> documents,
                               /** Lo mismo con la ejecución de cada documento, para mostrar sus fotos en el detalle. */
                               List<DocumentRef> documentRefs,
                               /** Patrulla: la ronda y la última foto rechazada de cada hito, cada uno con su decisión. null fuera de patrullas. */
                               PatrolRound patrol,
                               /** Estado en el listado de la Consola: PENDING, APPROVED (aprobada), DISCARDED o CONFIRMED (con incidente). */
                               String consoleStatus,
                               /** Observación que el Agente escribió en la app del Operador (la ejecución, la ronda o el ingreso de bitácora). «+ obs». */
                               String agentObservation,
                               /** Gestión: siempre Efectuado (la excepción es una ejecución terminada); el relevo tardío lleva su observación automática. */
                               String management,
                               /**
                                * Estado de la sanción que salió del incidente emitido desde la excepción (sanction.status), o null si no hay.
                                * Si hay varias, prima una vigente sobre una anulada o rechazada. Solo se lee: el circuito de la sanción
                                * (aprobación de las graves, impugnación, avisos de DHO) sigue en su pantalla.
                                */
                               String sanctionStatus,
                               /** Solo en la página: incidente más reciente notificado desde la excepción (null si no tiene). */
                               com.cajamarca.sgi.comando.operation.LinkedIncident incident) {
        ExceptionRow withIncident(com.cajamarca.sgi.comando.operation.LinkedIncident linked) {
            return new ExceptionRow(reviewId, executionId, module, validationType, groupName, taskName, employeeName, executedAt, reviewedAt,
                companyId, companyName, companyCode, clientName, city, pointName, postName, findings, reasonCode, matchScore, matchThreshold,
                simulated, status, monitorDecision, monitorComment, monitorBy, monitorAt, pointId, postId, employeeId, documents, documentRefs,
                patrol, consoleStatus, agentObservation, management, sanctionStatus, linked);
        }
    }
    public record DocumentRef(UUID executionId, String name) {}
    public record RoundCheckpoint(UUID reviewId, UUID executionId, String name, Double matchScore, Double matchThreshold, String monitorDecision) {}
    public record PatrolRound(UUID id, String name, Instant startedAt, Instant finishedAt, List<RoundCheckpoint> checkpoints, int passedCheckpoints) {}
    /** checkpoints: en una ronda de patrulla, la decisión de cada hito pendiente (cumple o no cumple); decision se deduce de ellas. */
    public record DecisionRequest(String decision, String comment, List<CheckpointDecision> checkpoints) {}
    public record CheckpointDecision(UUID reviewId, String decision) {}

    /** Excepciones dentro del alcance del usuario, de la más reciente a la más antigua (por defecto, los últimos 30 días). */
    @GET
    @SuppressWarnings("unchecked")
    public List<ExceptionRow> list(@QueryParam("from") String from, @QueryParam("to") String to) {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        LocalDate end = parse(to, LocalDate.now(ZONE));
        LocalDate start = parse(from, end.minusDays(30));
        if (end.isBefore(start)) throw new BadRequestException("La fecha fin no puede ser menor que la fecha inicio.");
        if (start.plusYears(1).isBefore(end)) throw new BadRequestException("El período consultado no puede ser mayor a 1 año.");
        List<Object[]> rows = em.createNativeQuery("""
            select id, company_id, company_name, company_code, client_name, city, point_name from (
              select r.id, p.company_id, co.name as company_name, co.code as company_code, p.client_name, p.city, p.name as point_name,
                     r.reviewed_at, row_number() over (partition by %s order by case when r.monitor_decision is null then 0 else 1 end, r.reviewed_at desc, r.id) as rn
              from visual_review r
              join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
              join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
              left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
              where r.instance_country_id=:tenant and r.status='FAILED' and p.company_id in (:companies)
                and r.reviewed_at>=:start and r.reviewed_at<:end
                %s) x
            where rn=1
            order by reviewed_at desc limit 300
            """.formatted(VISITOR_GROUP, EXCEPTION_FILTERS)).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("start", start.atStartOfDay(ZONE).toInstant()).setParameter("end", end.plusDays(1).atStartOfDay(ZONE).toInstant())
            .getResultList();
        List<ExceptionRow> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            VisualReview r = VisualReview.findById(row[0]);
            TaskExecution x = TaskExecution.findById(r.taskExecutionId);
            out.add(view(r, x, (UUID) row[1], str(row[2]), str(row[3]), str(row[4]), str(row[5]), str(row[6])));
        }
        return out;
    }

    /**
     * Estado de gestión de la Consola (Pendiente, Confirmada, Descartada, Aprobada): sin decisión → Pendiente; descartada
     * por el monitor → Descartada; confirmada (no cumple) → Confirmada. La decisión original queda en la revisión.
     */
    /**
     * Una excepción por ingreso: en Bitácora cada documento del visitante (cédula, credencial…) se valida por separado y todos
     * comparten el registro (group_id). Se muestra una sola fila por registro, con la revisión más reciente; el resto de los
     * documentos se listan dentro de ella. En una patrulla pasa lo mismo: los hitos fallidos de una ronda son una sola excepción
     * (patrol_execution_id) y se listan dentro de ella. Fuera de eso cada revisión es su propia excepción.
     */
    public static final String VISITOR_GROUP = "case when r.standard_target_type='LOGBOOK_FIELD' and t.group_id is not null then t.group_id::text "
        + "when t.patrol_execution_id is not null then t.patrol_execution_id::text else r.id::text end";

    /**
     * Los documentos de un visitante son alternativos (puede ingresar con cualquiera): si otro documento del mismo registro ya
     * fue aprobado por VISINT, el ingreso está validado y los que fallaron no generan excepción. Solo hay excepción cuando
     * ningún documento del registro cumple.
     */
    static final String NOT_VALIDATED_BY_ANOTHER_DOCUMENT = """
        and not (r.standard_target_type='LOGBOOK_FIELD' and t.group_id is not null and exists (
              select 1 from visual_review v2
              join task_execution t2 on t2.id=v2.task_execution_id and t2.instance_country_id=v2.instance_country_id
              where v2.instance_country_id=r.instance_country_id and t2.group_id=t.group_id
                and v2.standard_target_type='LOGBOOK_FIELD' and v2.status='PASSED'))""";

    /**
     * Patrullas: el monitorista solo ve rondas terminadas, con el resultado final de cada hito. La ronda entra cuando el agente
     * la cierra o, si nunca la cierra, cuando termina su turno; y de cada hito cuenta solo la última foto (si la retomó y pasó,
     * ese hito no es excepción).
     */
    static final String ONLY_FINISHED_PATROL_ROUNDS = """
        and (t.patrol_execution_id is null or (
              exists (select 1 from patrol_execution pe
                      left join operational_assignment pa on pa.id=pe.assignment_id and pa.instance_country_id=pe.instance_country_id
                      left join shift_occurrence ps on ps.id=pa.shift_occurrence_id and ps.instance_country_id=pa.instance_country_id
                      where pe.id=t.patrol_execution_id and pe.instance_country_id=t.instance_country_id
                        and (pe.finished_at is not null or ps.ends_at<current_timestamp))
              and not exists (select 1 from task_execution t3
                      where t3.instance_country_id=t.instance_country_id and t3.patrol_execution_id=t.patrol_execution_id
                        and t3.target_id=t.target_id and t3.capture_no>t.capture_no)))""";
    public static final String EXCEPTION_FILTERS = NOT_VALIDATED_BY_ANOTHER_DOCUMENT + " " + ONLY_FINISHED_PATROL_ROUNDS;

    /**
     * Incidente notificado (no borrador) desde la revisión: es lo que pasa una excepción aprobada a Confirmada, genere o no
     * sanción. El vínculo se guarda en el incidente (visintReviewId), igual que /api/incidents/visint-links.
     */
    static final String HAS_INCIDENT = "exists (select 1 from incident_notification i where i.instance_country_id=r.instance_country_id and i.status<>'DRAFT'"
        + " and i.payload_json like '%\"visintReviewId\"%' and cast(i.payload_json as jsonb)->>'visintReviewId'=r.id::text)";
    /**
     * Estado de la excepción completa (registro de Bitácora o ronda de patrulla): Pendiente si algún documento o hito sigue sin
     * decidir; Descartada si todos se descartaron; Aprobada si el monitorista la aprobó (alguno no cumple); y Confirmada cuando
     * de esa aprobación ya salió un incidente.
     */
    public static final String CONSOLE_STATUS = "case when bool_or(r.monitor_decision is null) over (partition by " + VISITOR_GROUP + ") then 'PENDING'"
        + " when bool_or(r.monitor_decision='CONFIRMED') over (partition by " + VISITOR_GROUP + ")"
        + " then case when bool_or(" + HAS_INCIDENT + ") over (partition by " + VISITOR_GROUP + ") then 'CONFIRMED' else 'APPROVED' end"
        + " else 'DISCARDED' end";
    /**
     * El Agente dejó observación en la ejecución (t), en su ronda o en su registro de Bitácora: mismo origen que agentObservation,
     * para que el filtro «Efectuado (con obs)» coincida con lo que muestra el detalle.
     */
    static final String HAS_OBSERVATION = "(exists(select 1 from task_execution ot where ot.instance_country_id=t.instance_country_id"
        + " and nullif(trim(ot.observation),'') is not null and (ot.id=t.id or ot.patrol_execution_id=t.patrol_execution_id"
        + " or (t.group_id is not null and ot.group_id=t.group_id)))"
        + " or exists(select 1 from operator_logbook_record ol where ol.instance_country_id=t.instance_country_id and ol.id=t.group_id"
        + " and nullif(trim(ol.comments),'') is not null))";
    public static final String CLOSED_LAST ="case when console_status in ('DISCARDED','CONFIRMED') then 1 else 0 end";
    /** Código del incidente emitido desde la excepción: se busca por él y se llega al caso original, que ya no tiene fila aparte. */
    static final String LINKED_INCIDENT_CODE = "coalesce((select string_agg(li.code,' ') from incident_notification li where li.status<>'DRAFT'"
        + " and li.payload_json like '%\"visintReviewId\"%' and cast(li.payload_json as jsonb)->>'visintReviewId'=x.id::text),'')";
    static final ConsolePage.Filters.Columns FILTER_COLUMNS =
        new ConsolePage.Filters.Columns("company_name", "client_name", "city", "point_name",
            "post_name", "coalesce(nullif(employee_name,''),'Agente sin ficha')", "console_status",
            "concat_ws(' ','VIS-'||upper(left(id::text,8)),client_name,point_name,post_name,coalesce(nullif(employee_name,''),'Agente sin ficha'),findings,"
                + LINKED_INCIDENT_CODE + ")");

    /**
     * Página de Excepciones VISINT con el total real (sin el tope de 300 del listado), con los filtros de la Consola.
     * Como la pantalla: primero las abiertas y al final las descartadas; dentro de cada grupo, por la revisión de VISINT.
     */
    @GET @Path("/page")
    @SuppressWarnings("unchecked")
    public ConsolePage<ExceptionRow> page(
            @QueryParam("from") String from, @QueryParam("to") String to,
            @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
            @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
            @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
            @QueryParam("responsible") String responsible, @QueryParam("status") String status,
            @QueryParam("management") String management, @QueryParam("visintState") String visintState,
            @QueryParam("monitoring") String monitoring) {
        ConsolePage.checkWindow(offset, limit);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        Instant rangeStart, rangeEnd;
        if (com.cajamarca.sgi.comando.common.CountryDayRange.isInstant(from) && com.cajamarca.sgi.comando.common.CountryDayRange.isInstant(to)) {
            var w = com.cajamarca.sgi.comando.common.CountryDayRange.instants(from, to);
            rangeStart = w.start(); rangeEnd = w.end();
        } else if ("PENDING".equals(status) && (from == null || from.isBlank())) {
            // Pendientes sin fecha de inicio: todas las abiertas, como el contador de Pendientes VISINT (/pending/summary). Una
            // excepción sin decisión no deja de estar pendiente por antigua.
            rangeStart = Instant.EPOCH; rangeEnd = parse(to, LocalDate.now(ZONE)).plusDays(1).atStartOfDay(ZONE).toInstant();
        } else {
            LocalDate end = parse(to, LocalDate.now(ZONE));
            LocalDate start = parse(from, end.minusDays(30));
            if (end.isBefore(start)) throw new BadRequestException("La fecha fin no puede ser menor que la fecha inicio.");
            if (start.plusYears(1).isBefore(end)) throw new BadRequestException("El período consultado no puede ser mayor a 1 año.");
            rangeStart = start.atStartOfDay(ZONE).toInstant(); rangeEnd = end.plusDays(1).atStartOfDay(ZONE).toInstant();
        }
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        Map<String, Object> params = new LinkedHashMap<>();
        String where = ConsolePage.Filters
            .of(query, company, client, city, point, post, responsible, status).where(FILTER_COLUMNS, params);
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        params.put("start", rangeStart); params.put("end", rangeEnd);
        params.put("lateCoverageGrace", com.cajamarca.sgi.comando.operation.NonComplianceResource.lateCoverageGraceMinutes(em, tenant.instanceCountryId()));
        String body = " " + """
             from (select r.id, p.company_id, co.name as company_name, co.code as company_code, p.client_name, p.city,
                          p.name as point_name, po.name as post_name, coalesce(e.full_name,t.username) as employee_name,
                          r.findings, r.reviewed_at, r.monitor_at, %s as console_status,
                          'Efectuado' as management,
                          -- Toda excepción es una foto bajo el umbral de VISINT: siempre «Efectuado (con obs)».
                          (r.status='FAILED' or %s or (t.execution_type in ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED') and t.group_id is not null and %s)) as has_observation,
                          bool_or(%s) over (partition by %s) as has_sanction,
                          row_number() over (partition by %s order by case when r.monitor_decision is null then 0 else 1 end, r.reviewed_at desc, r.id) as rn
                   from visual_review r
                   join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
                   join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
                   left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
                   left join post po on po.id=t.post_id and po.instance_country_id=t.instance_country_id
                   left join employee_operational_snapshot e on e.employee_id=t.employee_id and e.instance_country_id=t.instance_country_id
                   where r.instance_country_id=:tenant and r.status='FAILED' and p.company_id in (:companies)
                     and r.reviewed_at>=:start and r.reviewed_at<:end
                     %s) x
             where rn=1""".formatted(CONSOLE_STATUS, HAS_OBSERVATION, com.cajamarca.sgi.comando.operation.ConsoleStateFilter.lateRelief("t.group_id"),
                HAS_LIVE_SANCTION, VISITOR_GROUP, VISITOR_GROUP, EXCEPTION_FILTERS) + where
            + com.cajamarca.sgi.comando.operation.ConsoleStateFilter.forVisint(management, visintState, monitoring);
        Query count = em.createNativeQuery("select count(*)" + body);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        Query pageQuery = em.createNativeQuery("select id, company_id, company_name, company_code, client_name, city, point_name" + body
            + " order by " + CLOSED_LAST + ", reviewed_at desc, id limit :limit offset :offset");
        params.forEach(pageQuery::setParameter);
        pageQuery.setParameter("limit", limit).setParameter("offset", offset);
        List<Object[]> rows = pageQuery.getResultList();
        List<ExceptionRow> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            VisualReview r = VisualReview.findById(row[0]);
            TaskExecution x = TaskExecution.findById(r.taskExecutionId);
            out.add(view(r, x, (UUID) row[1], str(row[2]), str(row[3]), str(row[4]), str(row[5]), str(row[6])));
        }
        // El incidente de cada fila viaja con ella: la pantalla ya no lo pide aparte con los ids en la dirección (el firewall la bloqueaba).
        Map<String, com.cajamarca.sgi.comando.operation.LinkedIncident> incidents = com.cajamarca.sgi.comando.operation.IncidentNotificationResource
            .visintIncidents(em, tenant.instanceCountryId(), companies, scope.username(), out.stream().map(e -> e.reviewId().toString()).toList());
        return new ConsolePage<>(out.stream().map(e -> e.withIncident(incidents.get(e.reviewId().toString()))).toList(), total);
    }

    /**
     * Consola · Pendientes VISINT: tres subtotales que NO se suman (un caso de revisión humana puede además estar escalado):
     * <ul>
     *   <li>AUTOMATIC: evaluaciones en espera de VISINT (en cola o con reintento pendiente). No requieren acción humana.</li>
     *   <li>HUMAN: excepciones con rechazo de VISINT y decisión de Monitoreo pendiente (una por registro, como la bandeja).</li>
     *   <li>ESCALATED: evaluaciones que agotaron los reintentos con error final: no hay resultado automático y quedan para gestión.
     *       Es la única condición de "vencido o escalado" que existe hoy en la fuente; no hay plazo configurable.</li>
     * </ul>
     * Son estados actuales (casos abiertos), no dependen del período de la pantalla.
     */
    static final String PENDING_COLUMNS = """
        p.company_id, coalesce(nullif(co.name,''),'—') company_name, coalesce(nullif(p.client_name,''),'—') client_name,
        coalesce(nullif(p.city,''),'—') city, coalesce(nullif(p.name,''),'—') point_name, coalesce(nullif(po.name,''),'—') post_name,
        coalesce(nullif(e.full_name,''),nullif(t.username,''),'Agente sin ficha') employee_name,
        coalesce(r.reviewed_at,r.requested_at,r.created_at) at, r.status, coalesce(r.standard_target_type,'—') module, coalesce(r.findings,'') findings""";
    static final String PENDING_JOINS = """
        from visual_review r
        join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
        join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
        left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
        left join post po on po.id=t.post_id and po.instance_country_id=t.instance_country_id
        left join employee_operational_snapshot e on e.employee_id=t.employee_id and e.instance_country_id=t.instance_country_id
        where r.instance_country_id=:tenant and p.company_id in (:companies)""";
    static final String PENDING_OUT = "id,kind,company_id,company_name,client_name,city,point_name,post_name,employee_name,at,status,module,findings";
    static final String PENDING_UNION = "select r.id::text id,'AUTOMATIC' kind," + PENDING_COLUMNS + " " + PENDING_JOINS
        + " and r.status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE')"
        + " union all select " + PENDING_OUT + " from (select r.id::text id,'HUMAN' kind," + PENDING_COLUMNS
        + ", row_number() over (partition by " + VISITOR_GROUP + " order by r.reviewed_at desc, r.id) rn " + PENDING_JOINS
        + " and r.status='FAILED' and r.monitor_decision is null " + EXCEPTION_FILTERS + ") h where rn=1"
        + " union all select r.id::text id,'ESCALATED' kind," + PENDING_COLUMNS + " " + PENDING_JOINS + " and r.status='ERROR_FINAL'";
    static final ConsolePage.Filters.Columns PENDING_FILTERS = new ConsolePage.Filters.Columns("company_name", "client_name", "city", "point_name",
        "post_name", "employee_name", "kind", "concat_ws(' ','VIS-'||upper(left(id,8)),client_name,point_name,post_name,employee_name,findings)");

    public record PendingRow(String id, String kind, String module, String company, String client, String city, String point, String post,
                             String employee, Instant at, String status, String detail) {}
    public record PendingSummary(long automatic, long human, long escalated) {}

    /** Subtotales de Pendientes VISINT en el alcance del usuario (sin filtros de la Consola). */
    public PendingSummary pendingSummary() {
        return pendingSummary(null, null, null, null, null, null, null, null);
    }

    /**
     * Subtotales de Pendientes VISINT con los filtros de la Consola (texto, ubicación y responsable): la tarjeta y su detalle
     * ({@link #pendingPage}) cuentan el mismo conjunto. Sin filtros, todo el alcance del usuario.
     */
    @GET @Path("/pending/summary")
    @SuppressWarnings("unchecked")
    public PendingSummary pendingSummary(@QueryParam("query") String query, @QueryParam("company") String company,
            @QueryParam("client") String client, @QueryParam("city") String city, @QueryParam("point") String point,
            @QueryParam("post") String post, @QueryParam("responsible") String responsible, @QueryParam("kind") String kind) {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new PendingSummary(0, 0, 0);
        Map<String, Object> params = new LinkedHashMap<>();
        String where = ConsolePage.Filters.of(query, company, client, city, point, post, responsible, kind).where(PENDING_FILTERS, params);
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        List<Object[]> rows = ConsolePage.bind(em.createNativeQuery("select kind,count(*) from (" + PENDING_UNION + ") x where true" + where + " group by kind"), params)
            .getResultList();
        Map<String, Long> by = new HashMap<>();
        for (Object[] r : rows) by.put(String.valueOf(r[0]), ((Number) r[1]).longValue());
        return new PendingSummary(by.getOrDefault("AUTOMATIC", 0L), by.getOrDefault("HUMAN", 0L), by.getOrDefault("ESCALATED", 0L));
    }

    /** Detalle de un subtotal (kind = AUTOMATIC, HUMAN o ESCALATED) con los filtros de la Consola; mismo conjunto que su total. */
    @GET @Path("/pending/page")
    @SuppressWarnings("unchecked")
    public ConsolePage<PendingRow> pendingPage(@QueryParam("kind") String kind,
            @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
            @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
            @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
            @QueryParam("responsible") String responsible) {
        ConsolePage.checkWindow(offset, limit);
        if (kind == null || !Set.of("AUTOMATIC", "HUMAN", "ESCALATED").contains(kind)) throw new BadRequestException("Subtotal VISINT inválido.");
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        Map<String, Object> params = new LinkedHashMap<>();
        String where = ConsolePage.Filters.of(query, company, client, city, point, post, responsible, kind).where(PENDING_FILTERS, params);
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        String body = " from (" + PENDING_UNION + ") x where true" + where;
        Query count = em.createNativeQuery("select count(*)" + body);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        Query pageQuery = em.createNativeQuery("select id,kind,module,company_name,client_name,city,point_name,post_name,employee_name,at,status,findings" + body
            + " order by at desc, id limit :limit offset :offset");
        params.forEach(pageQuery::setParameter);
        pageQuery.setParameter("limit", limit).setParameter("offset", offset);
        List<Object[]> rows = pageQuery.getResultList();
        List<PendingRow> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            String status = str(r[10]);
            String detail = switch (String.valueOf(r[1])) {
                case "AUTOMATIC" -> "En espera de VISINT (" + ("ERROR_RETRYABLE".equals(status) ? "reintento pendiente" : "en cola") + ").";
                case "ESCALATED" -> "VISINT agotó los reintentos sin resultado: requiere gestión.";
                default -> str(r[11]) == null || str(r[11]).isBlank() ? "Rechazo de VISINT pendiente de decisión de Monitoreo." : str(r[11]);
            };
            Instant at = r[9] instanceof java.sql.Timestamp t ? t.toInstant() : r[9] instanceof java.time.OffsetDateTime d ? d.toInstant() : (Instant) r[9];
            out.add(new PendingRow(str(r[0]), str(r[1]), str(r[2]), str(r[3]), str(r[4]), str(r[5]), str(r[6]), str(r[7]), str(r[8]), at, status, detail));
        }
        return new ConsolePage<>(out, total);
    }

    /** Decisión del monitorista: CONFIRMED (no cumple, con la acción correctiva) o DISMISSED (sí cumple, con el motivo). */
    @POST @Path("/{reviewId}/decision")
    @RolesAllowed({"MONITOR", "COORDINADOR_COMPANIA", "ASISTENTE_COORDINACION"})
    @Transactional
    public ExceptionRow decide(@PathParam("reviewId") UUID reviewId, DecisionRequest body) {
        Map<UUID, String> perCheckpoint = checkpointDecisions(body);
        String decision = perCheckpoint.isEmpty() ? VisintExceptionRules.decision(body == null ? null : body.decision())
            : perCheckpoint.containsValue(VisintExceptionRules.CONFIRMED) ? VisintExceptionRules.CONFIRMED : VisintExceptionRules.DISMISSED;
        String comment = VisintExceptionRules.comment(decision, body == null ? null : body.comment());
        VisualReview r = VisualReview.find("id=?1 and instanceCountryId=?2", reviewId, tenant.instanceCountryId())
            .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (r == null) throw new NotFoundException("Excepción de VISINT no encontrada.");
        TaskExecution x = TaskExecution.findById(r.taskExecutionId);
        PointEntity point = PointEntity.find("id=?1 and instanceCountryId=?2", x.pointId, tenant.instanceCountryId()).firstResult();
        if (point == null) throw new NotFoundException("Punto no encontrado.");
        scope.requireCompanyForCompanyRoles(point.companyId);
        if (!"FAILED".equals(r.status)) throw new ClientErrorException("Solo se revisan las ejecuciones que VISINT marcó como no cumple.", 409);
        // Patrulla: se decide la ronda terminada, con la última foto de cada hito (la Consola no la muestra antes).
        if (x.patrolExecutionId != null && ((Number) em.createNativeQuery("""
                select count(*) from visual_review r join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
                where r.id=:id""" + " " + ONLY_FINISHED_PATROL_ROUNDS).setParameter("id", r.id).getSingleResult()).longValue() == 0)
            throw new ClientErrorException("La ronda de patrulla sigue en curso o ese hito se volvió a tomar; se revisa cuando termine.", 409);
        if (r.monitorDecision != null) {
            if (r.monitorDecision.equals(decision)) return reload(r, x, point);
            throw new ClientErrorException("La excepción ya fue revisada por " + r.monitorBy + ".", 409);
        }
        if (!perCheckpoint.isEmpty()) {
            if (x.patrolExecutionId == null) throw new BadRequestException("La decisión por hito es solo para rondas de patrulla.");
            Set<UUID> pending = new HashSet<>();
            for (RoundCheckpoint c : roundCheckpoints(x.patrolExecutionId)) if (c.monitorDecision() == null) pending.add(c.reviewId());
            if (!pending.equals(perCheckpoint.keySet())) throw new BadRequestException("Indique si cumple o no cumple cada hito pendiente de la ronda.");
        }
        r.monitorDecision = perCheckpoint.isEmpty() ? decision : perCheckpoint.get(r.id);
        r.monitorComment = comment;
        r.monitorBy = scope.username();
        r.monitorRole = Arrays.stream(REVIEWER_ROLES).filter(identity::hasRole).findFirst().orElse(null);
        r.monitorAt = Instant.now();
        // Bitácora: la decisión vale para todos los documentos rechazados del mismo registro que sigan pendientes.
        if ("LOGBOOK_FIELD".equals(r.standardTargetType) && x.groupId != null) {
            int same = em.createNativeQuery("""
                update visual_review v set monitor_decision=:d, monitor_comment=:c, monitor_by=:by, monitor_role=:role, monitor_at=:at
                from task_execution t
                where t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id
                  and t.group_id=:g and v.instance_country_id=:tenant and v.id<>:id
                  and v.standard_target_type='LOGBOOK_FIELD' and v.status='FAILED' and v.monitor_decision is null
                """).setParameter("d", r.monitorDecision).setParameter("c", r.monitorComment).setParameter("by", r.monitorBy)
                .setParameter("role", r.monitorRole).setParameter("at", r.monitorAt).setParameter("g", x.groupId)
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("id", r.id).executeUpdate();
            if (same > 0) LOG.infof("visint_exception_group_reviewed group=%s extra=%d decision=%s", x.groupId, same, decision);
        }
        // Patrulla, hito por hito: cada hito pendiente queda con su propia decisión y el mismo comentario de la ronda.
        for (Map.Entry<UUID, String> c : perCheckpoint.entrySet()) {
            if (c.getKey().equals(r.id)) continue;
            em.createNativeQuery("""
                update visual_review set monitor_decision=:d, monitor_comment=:c, monitor_by=:by, monitor_role=:role, monitor_at=:at
                where id=:id and instance_country_id=:tenant and status='FAILED' and monitor_decision is null
                """).setParameter("d", c.getValue()).setParameter("c", r.monitorComment).setParameter("by", r.monitorBy)
                .setParameter("role", r.monitorRole).setParameter("at", r.monitorAt).setParameter("id", c.getKey())
                .setParameter("tenant", tenant.instanceCountryId()).executeUpdate();
        }
        if (!perCheckpoint.isEmpty()) LOG.infof("visint_exception_patrol_checkpoints patrol=%s decisions=%s", x.patrolExecutionId, perCheckpoint);
        // Patrulla sin detalle por hito: la decisión vale para todos los hitos rechazados de la ronda que sigan pendientes.
        if (x.patrolExecutionId != null && perCheckpoint.isEmpty()) {
            int same = em.createNativeQuery("""
                update visual_review v set monitor_decision=:d, monitor_comment=:c, monitor_by=:by, monitor_role=:role, monitor_at=:at
                from task_execution t
                where t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id
                  and t.patrol_execution_id=:p and v.instance_country_id=:tenant and v.id<>:id
                  and v.status='FAILED' and v.monitor_decision is null
                """).setParameter("d", r.monitorDecision).setParameter("c", r.monitorComment).setParameter("by", r.monitorBy)
                .setParameter("role", r.monitorRole).setParameter("at", r.monitorAt).setParameter("p", x.patrolExecutionId)
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("id", r.id).executeUpdate();
            if (same > 0) LOG.infof("visint_exception_patrol_reviewed patrol=%s extra=%d decision=%s", x.patrolExecutionId, same, decision);
        }
        LOG.infof("visint_exception_reviewed review=%s execution=%s decision=%s by=%s", r.id, x.id, decision, r.monitorBy);
        return reload(r, x, point);
    }

    private ExceptionRow reload(VisualReview r, TaskExecution x, PointEntity point) {
        Object[] c = (Object[]) em.createNativeQuery("select name, code from company where id=:id and instance_country_id=:t")
            .setParameter("id", point.companyId).setParameter("t", tenant.instanceCountryId()).getResultStream().findFirst().orElse(new Object[2]);
        return view(r, x, point.companyId, str(c[0]), str(c[1]), point.clientName, point.city, point.name);
    }

    /** Nombre de quien decidió (empleado o perfil del usuario), como en la trazabilidad del caso; si no lo hay, el usuario. */
    private String monitorName(String username) {
        if (username == null || username.isBlank()) return username;
        try {
            Object name = em.createNativeQuery("select " + com.cajamarca.sgi.comando.console.ConsoleCaseResource.userName(":u"))
                .setParameter("t", tenant.instanceCountryId()).setParameter("u", username).getSingleResult();
            return name == null || name.toString().isBlank() ? username : name.toString();
        } catch (RuntimeException e) {
            return username;
        }
    }

    private ExceptionRow view(VisualReview r, TaskExecution x, UUID companyId, String companyName, String companyCode,
                              String clientName, String city, String pointName) {
        OperationResource.ExecutionRow e = operation.row(x);
        PatrolRound round = x.patrolExecutionId == null ? null : patrolRound(x.patrolExecutionId);
        List<DocumentRef> refs = round == null ? documentRefs(r, x, e.taskName())
            : round.checkpoints().stream().map(c -> new DocumentRef(c.executionId(), c.name())).toList();
        // La ronda se decide completa: pendiente si algún hito falta, no cumple si alguno no cumple, cumple si todos cumplen.
        String decision = round == null ? r.monitorDecision
            : round.checkpoints().stream().anyMatch(c -> c.monitorDecision() == null) ? null
            : round.checkpoints().stream().anyMatch(c -> VisintExceptionRules.CONFIRMED.equals(c.monitorDecision())) ? VisintExceptionRules.CONFIRMED
            : VisintExceptionRules.DISMISSED;
        return new ExceptionRow(r.id, x.id, e.module(), r.validationType, e.groupName(), e.taskName(), e.employeeName(), x.executedAt,
            r.reviewedAt, companyId, companyName, companyCode, clientName, city, pointName, e.postName(), r.findings, r.reasonCode,
            r.matchScore, r.matchThreshold != null ? r.matchThreshold : matchSettings.threshold(tenant.instanceCountryId()), r.simulated, r.status,
            decision, r.monitorComment, monitorName(r.monitorBy), r.monitorAt, x.pointId, x.postId, x.employeeId,
            refs.stream().map(DocumentRef::name).toList(), refs, round, consoleStatus(decision, round, r, x), observationWithLateRelief(x), "Efectuado",
            VisintExceptionRules.CONFIRMED.equals(decision) ? sanctionStatus(reviewIds(round, r, x)) : null, null);
    }

    /**
     * La revisión r tiene un incidente emitido (no borrador) con una sanción vigente: mismo criterio que {@link #sanctionStatus}
     * con rejectedState de la pantalla («Rechazado con sanción»). Subconsulta sin correlación: se resuelve una sola vez.
     */
    static final String HAS_LIVE_SANCTION = """
        r.id::text in (select cast(i.payload_json as jsonb)->>'visintReviewId' from sanction s
          join incident_notification i on i.id=s.origin_id and i.instance_country_id=s.instance_country_id
         where s.instance_country_id=:tenant and s.origin_type='INCIDENT' and i.status<>'DRAFT' and s.status not in ('ANNULLED','REJECTED')
           and i.payload_json like '%"visintReviewId"%')""";

    /** Estado de la sanción de los incidentes emitidos desde estas revisiones: primero la vigente, luego la más reciente. */
    @SuppressWarnings("unchecked")
    String sanctionStatus(List<String> reviewIds) {
        List<Object> rows = em.createNativeQuery("""
            select s.status from sanction s
              join incident_notification i on i.id=s.origin_id and i.instance_country_id=s.instance_country_id
             where s.instance_country_id=:tenant and s.origin_type='INCIDENT' and i.status<>'DRAFT'
               and i.payload_json like '%"visintReviewId"%' and cast(i.payload_json as jsonb)->>'visintReviewId' in (:ids)
             order by case when s.status in ('ANNULLED','REJECTED') then 1 else 0 end, s.created_at desc
             limit 1""").setParameter("tenant", tenant.instanceCountryId()).setParameter("ids", reviewIds).getResultList();
        return rows.isEmpty() || rows.getFirst() == null ? null : rows.getFirst().toString();
    }

    /**
     * Texto de observación que llenó el Agente en la app del Operador: el de la ejecución o, si es una ronda o un ingreso de
     * bitácora, el de cualquiera de sus ejecuciones (y el comentario del ingreso). null si no escribió nada.
     */
    /**
     * Observación del caso: la automática del relevo ejecutado tarde («Relevo Ejecutado Tardío (+Xm)», mismo criterio que
     * has_observation de {@link #page}) seguida de la que escribió el Agente. Con ella el relevo queda «Efectuado (con obs)».
     */
    String observationWithLateRelief(TaskExecution x) {
        String agent = agentObservation(x);
        if (x.groupId == null || !RELIEF_TYPES.contains(x.executionType)) return agent;
        Object note = em.createNativeQuery("select " + com.cajamarca.sgi.comando.operation.ConsoleStateFilter.lateReliefNote("cast(:grp as uuid)"))
            .setParameter("grp", x.groupId.toString())
            .setParameter("lateCoverageGrace", com.cajamarca.sgi.comando.operation.NonComplianceResource.lateCoverageGraceMinutes(em, x.instanceCountryId))
            .getSingleResult();
        if (note == null) return agent;
        return agent == null ? note.toString() : note + " · " + agent;
    }
    static final Set<String> RELIEF_TYPES = Set.of("RELIEF_STATION_CAPTURED", "RELIEF_FACE_CAPTURED");

    String agentObservation(TaskExecution x) {
        List<?> rows = em.createNativeQuery("""
                select string_agg(distinct o, ' · ') from (
                  select nullif(trim(t.observation),'') o from task_execution t
                   where t.instance_country_id=:tenant and (t.id=:id
                     or (cast(:patrol as uuid) is not null and t.patrol_execution_id=cast(:patrol as uuid))
                     or (cast(:grp as uuid) is not null and t.group_id=cast(:grp as uuid)))
                  union all
                  select nullif(trim(l.comments),'') from operator_logbook_record l
                   where l.instance_country_id=:tenant and l.id=cast(:grp as uuid)) s""")
            .setParameter("tenant", x.instanceCountryId).setParameter("id", x.id)
            .setParameter("patrol", x.patrolExecutionId == null ? null : x.patrolExecutionId.toString())
            .setParameter("grp", x.groupId == null ? null : x.groupId.toString())
            .getResultList();
        return rows.isEmpty() || rows.getFirst() == null ? null : rows.getFirst().toString();
    }

    /** Revisiones que forman la excepción completa: la propia, los hitos de la ronda o los documentos del mismo registro de Bitácora. */
    @SuppressWarnings("unchecked")
    private List<String> reviewIds(PatrolRound round, VisualReview r, TaskExecution x) {
        List<UUID> ids = new ArrayList<>(List.of(r.id));
        if (round != null) round.checkpoints().forEach(c -> ids.add(c.reviewId()));
        else if ("LOGBOOK_FIELD".equals(r.standardTargetType) && x.groupId != null)
            ids.addAll((List<UUID>) em.createNativeQuery("""
                select v.id from visual_review v join task_execution t on t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id
                where v.instance_country_id=:tenant and t.group_id=:g and v.standard_target_type='LOGBOOK_FIELD' and v.status='FAILED'
                """).setParameter("tenant", tenant.instanceCountryId()).setParameter("g", x.groupId).getResultList());
        return ids.stream().map(UUID::toString).distinct().toList();
    }

    /** Mismo criterio que CONSOLE_STATUS, para la excepción ya armada. */
    @SuppressWarnings("unchecked")
    private String consoleStatus(String decision, PatrolRound round, VisualReview r, TaskExecution x) {
        if (decision == null) return "PENDING";
        if (VisintExceptionRules.DISMISSED.equals(decision)) return "DISCARDED";
        List<String> text = reviewIds(round, r, x);
        long incidents = ((Number) em.createNativeQuery("""
            select count(*) from incident_notification i where i.instance_country_id=:tenant and i.status<>'DRAFT'
              and i.payload_json like '%"visintReviewId"%' and cast(i.payload_json as jsonb)->>'visintReviewId' in (:ids)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("ids", text).getSingleResult()).longValue();
        return incidents > 0 ? "CONFIRMED" : "APPROVED";
    }

    private static Map<UUID, String> checkpointDecisions(DecisionRequest body) {
        Map<UUID, String> out = new LinkedHashMap<>();
        if (body == null || body.checkpoints() == null) return out;
        for (CheckpointDecision c : body.checkpoints()) {
            if (c == null || c.reviewId() == null) throw new BadRequestException("Falta el hito de la decisión.");
            out.put(c.reviewId(), VisintExceptionRules.decision(c.decision()));
        }
        return out;
    }

    /** Hitos de la ronda con su última foto rechazada por VISINT, en el orden en que se tomaron. */
    @SuppressWarnings("unchecked")
    List<RoundCheckpoint> roundCheckpoints(UUID patrolExecutionId) {
        List<Object[]> rows = em.createNativeQuery("""
            select v.id, t.id, v.match_score, v.match_threshold, v.monitor_decision from visual_review v
            join task_execution t on t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id
            where v.instance_country_id=:tenant and t.patrol_execution_id=:p and v.status='FAILED'
              and not exists (select 1 from task_execution t3 where t3.instance_country_id=t.instance_country_id
                    and t3.patrol_execution_id=t.patrol_execution_id and t3.target_id=t.target_id and t3.capture_no>t.capture_no)
            order by t.executed_at, t.id
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("p", patrolExecutionId).getResultList();
        List<RoundCheckpoint> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            TaskExecution t = TaskExecution.findById(row[1]);
            String name = t == null ? null : operation.row(t).taskName();
            out.add(new RoundCheckpoint((UUID) row[0], (UUID) row[1], name == null || name.isBlank() ? "Hito" : name,
                row[2] == null ? null : ((Number) row[2]).doubleValue(),
                row[3] == null ? matchSettings.threshold(tenant.instanceCountryId()) : ((Number) row[3]).doubleValue(), str(row[4])));
        }
        return out;
    }

    private PatrolRound patrolRound(UUID patrolExecutionId) {
        Object[] pe = (Object[]) em.createNativeQuery("""
            select coalesce(pd.name,'Patrulla'), pe.started_at, pe.finished_at from patrol_execution pe
            left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
            left join patrol_definition pd on pd.id=coalesce(pe.patrol_definition_id,pp.patrol_definition_id) and pd.instance_country_id=pe.instance_country_id
            where pe.id=:p and pe.instance_country_id=:tenant
            """).setParameter("p", patrolExecutionId).setParameter("tenant", tenant.instanceCountryId()).getResultStream().findFirst().orElse(null);
        return new PatrolRound(patrolExecutionId, pe == null ? "Patrulla" : str(pe[0]), pe == null ? null : instant(pe[1]),
            pe == null ? null : instant(pe[2]), roundCheckpoints(patrolExecutionId), passedCheckpoints(patrolExecutionId));
    }

    /** Hitos que el agente dejó cumplidos. Junto con los rechazados distingue Observada de Rechazada. */
    private int passedCheckpoints(UUID patrolExecutionId) {
        Number count = (Number) em.createNativeQuery("""
            select count(*) from patrol_checkpoint_execution
            where instance_country_id=:tenant and patrol_execution_id=:p and result='CUMPLIDO'
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("p", patrolExecutionId).getSingleResult();
        return count == null ? 0 : count.intValue();
    }

    private static Instant instant(Object v) {
        return v == null ? null : v instanceof Instant i ? i : v instanceof java.time.OffsetDateTime o ? o.toInstant()
            : v instanceof java.sql.Timestamp ts ? ts.toInstant() : Instant.parse(v.toString());
    }

    /** Documentos rechazados del mismo registro del visitante (solo Bitácora); en el resto, la propia ejecución. */
    @SuppressWarnings("unchecked")
    private List<DocumentRef> documentRefs(VisualReview r, TaskExecution x, String own) {
        List<DocumentRef> self = own == null ? List.of() : List.of(new DocumentRef(x.id, own));
        if (!"LOGBOOK_FIELD".equals(r.standardTargetType) || x.groupId == null) return self;
        List<Object> ids = em.createNativeQuery("""
            select t.id from visual_review v
            join task_execution t on t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id
            where v.instance_country_id=:tenant and t.group_id=:g and v.standard_target_type='LOGBOOK_FIELD' and v.status='FAILED'
            order by t.executed_at, t.id
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("g", x.groupId).getResultList();
        Map<String, DocumentRef> byName = new LinkedHashMap<>();
        for (Object id : ids) {
            TaskExecution other = TaskExecution.findById(id);
            String name = other == null ? null : operation.row(other).taskName();
            if (name != null && !name.isBlank()) byName.put(name, new DocumentRef(other.id, name));
        }
        return byName.isEmpty() ? self : List.copyOf(byName.values());
    }

    private static LocalDate parse(String value, LocalDate fallback) {
        if (value == null || value.isBlank()) return fallback;
        try { return LocalDate.parse(value.trim()); }
        catch (DateTimeException e) { throw new BadRequestException("Fecha inválida: " + value); }
    }
    private static String str(Object v) { return v == null ? null : v.toString(); }
}
