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
                               /** Rol con el que decidió (MONITOR, COORDINADOR_COMPANIA…); null si aún no se decide. */
                               String monitorRole,
                               UUID pointId, UUID postId, UUID employeeId,
                               /** Bitácora: documentos rechazados del mismo registro del visitante (una sola excepción por ingreso). */
                               List<String> documents,
                               /** Lo mismo con la ejecución de cada documento, para mostrar sus fotos en el detalle. */
                               List<DocumentRef> documentRefs,
                               /** Patrulla: la ronda y la última foto rechazada de cada hito, cada uno con su decisión. null fuera de patrullas. */
                               PatrolRound patrol,
                               /** Relevo: todas las fotos del mismo relevo que VISINT observó (puesto, rostro, porte); una sola decisión para todas. null fuera de relevos. */
                               List<ReliefObservation> relief,
                               /** Estado en el listado de la Consola: PENDING, APPROVED (aprobada), DISCARDED o CONFIRMED (con incidente). */
                               String consoleStatus,
                               /** Observación que el Agente escribió en la app del Operador (la ejecución, la ronda o el ingreso de bitácora). Solo informa. */
                               String agentObservation,
                               /** Motivo de «(con obs)»: la foto rechazada y, en un relevo, su envío tardío y los activos dañados o no encontrados. */
                               String observationReason,
                               /** Gestión: siempre Efectuado (la excepción es una ejecución terminada); se lee «(con obs)» por su foto rechazada. */
                               String management,
                               /**
                                * Estado de la sanción que salió del incidente emitido desde la excepción (sanction.status), o null si no hay.
                                * Si hay varias, prima una vigente sobre una anulada o rechazada. Solo se lee: el circuito de la sanción
                                * (aprobación de las graves, impugnación, avisos de DHO) sigue en su pantalla.
                                */
                               String sanctionStatus,
                               /** Solo en la página: incidente más reciente notificado desde la excepción (null si no tiene). */
                               com.cajamarca.sgi.comando.operation.LinkedIncident incident,
                               /** Relevo que además se registró tarde: es el mismo caso, con una sola fila y una sola decisión. null en lo demás. */
                               com.cajamarca.sgi.comando.operation.NonComplianceResource.LateRelief late) {
        ExceptionRow withIncident(com.cajamarca.sgi.comando.operation.LinkedIncident linked) {
            return new ExceptionRow(reviewId, executionId, module, validationType, groupName, taskName, employeeName, executedAt, reviewedAt,
                companyId, companyName, companyCode, clientName, city, pointName, postName, findings, reasonCode, matchScore, matchThreshold,
                simulated, status, monitorDecision, monitorComment, monitorBy, monitorAt, monitorRole, pointId, postId, employeeId, documents, documentRefs,
                patrol, relief, consoleStatus, agentObservation, observationReason, management, sanctionStatus, linked, late);
        }
        /**
         * El estado sale de los dos motivos: pendiente mientras falte decidir las fotos; después, si la tardanza ya tiene su incidente
         * emitido, el caso está rechazado (con la sanción de cualquiera de los dos). Igual que console_status y has_sanction en la página.
         */
        ExceptionRow withLate(com.cajamarca.sgi.comando.operation.NonComplianceResource.LateRelief found) {
            boolean issued = found.incident() != null && !"DRAFT".equals(found.incident().status()) && !"PENDING".equals(consoleStatus);
            String sanction = issued && (sanctionStatus == null || DEAD_SANCTIONS.contains(sanctionStatus)) && found.incident().sanctionStatus() != null
                ? found.incident().sanctionStatus() : sanctionStatus;
            return new ExceptionRow(reviewId, executionId, module, validationType, groupName, taskName, employeeName, executedAt, reviewedAt,
                companyId, companyName, companyCode, clientName, city, pointName, postName, findings, reasonCode, matchScore, matchThreshold,
                simulated, status, monitorDecision, monitorComment, monitorBy, monitorAt, monitorRole, pointId, postId, employeeId, documents, documentRefs,
                patrol, relief, issued ? "CONFIRMED" : consoleStatus, agentObservation, observationReason, management, sanction, incident, found);
        }
    }
    private static final Set<String> DEAD_SANCTIONS = Set.of("ANNULLED", "REJECTED");
    public record DocumentRef(UUID executionId, String name) {}
    public record ReliefObservation(UUID reviewId, UUID executionId, String validationType, String name, String reasonCode, Double matchScore,
                                    double matchThreshold, boolean simulated, Instant executedAt, Instant reviewedAt, String monitorDecision,
                                    String monitorComment, String monitorBy, Instant monitorAt) {}
    public record RoundCheckpoint(UUID reviewId, UUID executionId, String name, Double matchScore, Double matchThreshold, String monitorDecision) {}
    public record PatrolRound(UUID id, String name, Instant startedAt, Instant finishedAt, List<RoundCheckpoint> checkpoints, int passedCheckpoints) {}
    /**
     * checkpoints: en una ronda de patrulla, la decisión de cada hito pendiente (cumple o no cumple); decision se deduce de ellas.
     * seen: en un relevo, las observaciones que el monitorista tenía en pantalla; una que VISINT entregue después sigue pendiente.
     */
    public record DecisionRequest(String decision, String comment, List<CheckpointDecision> checkpoints, List<UUID> seen) {}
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
                and %s
                %s) x
            where rn=1 and reviewed_at>=:start and reviewed_at<:end
            order by reviewed_at desc limit 300
            """.formatted(VISITOR_GROUP, IN_RANGE, EXCEPTION_FILTERS)).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("start", start.atStartOfDay(ZONE).toInstant()).setParameter("end", end.plusDays(1).atStartOfDay(ZONE).toInstant())
            .getResultList();
        List<ExceptionRow> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            VisualReview r = VisualReview.findById(row[0]);
            TaskExecution x = TaskExecution.findById(r.taskExecutionId);
            out.add(view(r, x, (UUID) row[1], str(row[2]), str(row[3]), str(row[4]), str(row[5]), str(row[6])));
        }
        return withLate(out, companies);
    }

    /** Une a cada relevo observado su registro tardío (mismo turno y mismo agente), que ya no sale en una fila aparte. */
    private List<ExceptionRow> withLate(List<ExceptionRow> rows, Set<UUID> companies) {
        Map<UUID, UUID> assignments = new HashMap<>();
        for (ExceptionRow e : rows) if (e.relief() != null) {
            TaskExecution x = TaskExecution.findById(e.executionId());
            if (x.assignmentId != null) assignments.put(e.reviewId(), x.assignmentId);
        }
        if (assignments.isEmpty()) return rows;
        Map<String, com.cajamarca.sgi.comando.operation.NonComplianceResource.LateRelief> late = new HashMap<>();
        for (var l : com.cajamarca.sgi.comando.operation.NonComplianceResource.lateReliefs(em, tenant.instanceCountryId(), companies, scope.username(), assignments.values()))
            late.put(l.assignmentId() + ":" + l.employeeId(), l);
        return rows.stream().map(e -> {
            var found = late.get(assignments.get(e.reviewId()) + ":" + e.employeeId());
            return found == null ? e : e.withLate(found);
        }).toList();
    }

    /** Excepciones VISINT de los relevos registrados tarde de esas asignaciones, por el id de su incumplimiento («RELEVO:…»). */
    @SuppressWarnings("unchecked")
    public Map<String, ExceptionRow> lateReliefCases(Collection<UUID> assignmentIds) {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty() || assignmentIds.isEmpty()) return Map.of();
        List<Object[]> rows = em.createNativeQuery("""
            select distinct on (t.assignment_id, t.employee_id) r.id, p.company_id, co.name as company_name, co.code as company_code, p.client_name, p.city, p.name as point_name
              from visual_review r
              join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
              join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
              left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
             where r.instance_country_id=:tenant and r.status='FAILED' and p.company_id in (:companies) and t.group_id is not null
               and t.assignment_id in (:assignments) and %s %s
               and t.group_id in (select rs.id from operator_relief_submission rs where rs.instance_country_id=:tenant and rs.assignment_id in (:assignments))
             order by t.assignment_id, t.employee_id, case when r.monitor_decision is null then 0 else 1 end, r.reviewed_at desc, r.id
            """.formatted(IS_RELIEF, EXCEPTION_FILTERS)).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("assignments", assignmentIds).getResultList();
        List<ExceptionRow> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            VisualReview r = VisualReview.findById(row[0]);
            out.add(view(r, TaskExecution.findById(r.taskExecutionId), (UUID) row[1], str(row[2]), str(row[3]), str(row[4]), str(row[5]), str(row[6])));
        }
        Map<String, ExceptionRow> byCase = new HashMap<>();
        for (ExceptionRow e : withIncidents(withLate(out, companies), companies)) if (e.late() != null) byCase.put(e.late().caseId(), e);
        return byCase;
    }

    /** El incidente de cada fila viaja con ella: la pantalla ya no lo pide aparte con los ids en la dirección (el firewall la bloqueaba). */
    private List<ExceptionRow> withIncidents(List<ExceptionRow> rows, Set<UUID> companies) {
        Map<String, com.cajamarca.sgi.comando.operation.LinkedIncident> incidents = com.cajamarca.sgi.comando.operation.IncidentNotificationResource
            .visintIncidents(em, tenant.instanceCountryId(), companies, scope.username(), rows.stream().flatMap(e -> caseReviewIds(e).stream()).toList());
        return rows.stream().map(e -> e.withIncident(caseIncident(e, incidents))).toList();
    }

    /**
     * Estado de gestión de la Consola (Pendiente, Confirmada, Descartada, Aprobada): sin decisión → Pendiente; descartada
     * por el monitor → Descartada; confirmada (no cumple) → Confirmada. La decisión original queda en la revisión.
     */
    /**
     * Una excepción por ingreso: en Bitácora cada documento del visitante (cédula, credencial…) se valida por separado y todos
     * comparten el registro (group_id). Se muestra una sola fila por registro, con la revisión más reciente; el resto de los
     * documentos se listan dentro de ella. En una patrulla pasa lo mismo: los hitos fallidos de una ronda son una sola excepción
     * (patrol_execution_id) y se listan dentro de ella. En un relevo también: el puesto, el rostro y el porte del mismo relevo
     * (group_id) son un solo caso con una sola decisión. Fuera de eso cada revisión es su propia excepción.
     */
    public static final String IS_RELIEF = "t.execution_type in ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED','RELIEF_UNIFORM_CAPTURED')";
    public static final String VISITOR_GROUP = "case when r.standard_target_type='LOGBOOK_FIELD' and t.group_id is not null then t.group_id::text "
        + "when t.patrol_execution_id is not null then t.patrol_execution_id::text "
        + "when " + IS_RELIEF + " and t.group_id is not null then t.group_id::text else r.id::text end";
    /**
     * Revisiones del período. Un relevo entra completo aunque sus fotos se hayan revisado a ambos lados del corte (medianoche, cambio
     * de turno): su estado y sus códigos salen de todas. La fecha del caso, que es la de su fila, se filtra después.
     */
    static final String IN_RANGE = "((r.reviewed_at>=:start and r.reviewed_at<:end) or (" + IS_RELIEF + " and t.group_id in ("
        + "select t5.group_id from task_execution t5 join visual_review r5 on r5.task_execution_id=t5.id and r5.instance_country_id=t5.instance_country_id"
        + " where r5.instance_country_id=:tenant and r5.status='FAILED' and " + IS_RELIEF.replace("t.", "t5.") + " and r5.reviewed_at>=:start and r5.reviewed_at<:end)))";
    /** Asignaciones cuyo relevo tiene alguna foto rechazada por VISINT en el período. */
    private static final String REVIEWED_RELIEFS = "select t6.assignment_id from task_execution t6 join visual_review r6 on r6.task_execution_id=t6.id and r6.instance_country_id=t6.instance_country_id"
        + " where r6.instance_country_id=:tenant and r6.status='FAILED' and t6.assignment_id is not null and " + IS_RELIEF.replace("t.", "t6.") + " and r6.reviewed_at>=:start and r6.reviewed_at<:end";
    /** Códigos VIS-… de todas las revisiones del caso: se encuentra con cualquiera, no solo con el que muestra la fila. */
    public static final String GROUP_CODES = "string_agg('VIS-'||upper(left(r.id::text,8)),' ') over (partition by " + VISITOR_GROUP + ")";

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
    /** Porte (VISINT Porte) oculto en la Consola por ahora: sus revisiones no salen en las tarjetas ni en los listados. */
    static final String HIDE_UNIFORM = " and r.validation_type is distinct from 'UNIFORM'";
    public static final String EXCEPTION_FILTERS = NOT_VALIDATED_BY_ANOTHER_DOCUMENT + " " + ONLY_FINISHED_PATROL_ROUNDS + HIDE_UNIFORM;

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
    public static final String CLOSED_LAST ="case when console_status in ('DISCARDED','CONFIRMED') then 1 else 0 end";
    /** Código del incidente emitido desde la excepción: se busca por él y se llega al caso original, que ya no tiene fila aparte. */
    public static final String LINKED_INCIDENT_CODE = "coalesce((select string_agg(li.code,' ') from incident_notification li where li.status<>'DRAFT'"
        + " and li.payload_json like '%\"visintReviewId\"%' and position(cast(li.payload_json as jsonb)->>'visintReviewId' in x.group_ids)>0),'')";
    static final ConsolePage.Filters.Columns FILTER_COLUMNS =
        new ConsolePage.Filters.Columns("company_name", "client_name", "city", "point_name",
            "post_name", "coalesce(nullif(employee_name,''),'Agente sin ficha')", "console_status",
            "concat_ws(' ',codes,client_name,point_name,post_name,coalesce(nullif(employee_name,''),'Agente sin ficha'),findings,"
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
        params.putAll(com.cajamarca.sgi.comando.operation.NonComplianceResource.lateReliefParams(em, tenant.instanceCountryId(), Instant.now()));
        String body = " " + """
             from (select y.id, y.company_id, y.company_name, y.company_code, y.client_name, y.city, y.point_name, y.post_name, y.employee_name,
                          y.findings, y.reviewed_at, y.monitor_at, y.management, y.has_observation, y.group_ids,
                          -- Relevo que además se registró tarde (lr): un solo caso, con el estado, los códigos y la fecha de los dos.
                          case when y.case_status<>'PENDING' and lr.handled then 'CONFIRMED' else y.case_status end as console_status,
                          (y.has_sanction or coalesce(lr.live_sanction,false)) as has_sanction,
                          concat_ws(' ', y.codes, lr.texts) as codes, coalesce(lr.expected_from, y.reviewed_at) as fact_at
             from (select r.id, t.assignment_id, t.employee_id, (%s and t.group_id is not null) as is_relief,
                          p.company_id, co.name as company_name, co.code as company_code, p.client_name, p.city,
                          p.name as point_name, po.name as post_name, coalesce(e.full_name,t.username) as employee_name,
                          r.findings, r.reviewed_at, r.monitor_at, %s as case_status,
                          'Efectuado' as management,
                          -- Toda excepción es una foto bajo el umbral de VISINT: siempre «Efectuado (con obs)».
                          (r.status='FAILED') as has_observation,
                          bool_or(%s) over (partition by %s) as has_sanction,
                          %s as codes, string_agg(r.id::text,' ') over (partition by %s) as group_ids,
                          row_number() over (partition by %s order by case when r.monitor_decision is null then 0 else 1 end, r.reviewed_at desc, r.id) as rn
                   from visual_review r
                   join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
                   join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
                   left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
                   left join post po on po.id=t.post_id and po.instance_country_id=t.instance_country_id
                   left join employee_operational_snapshot e on e.employee_id=t.employee_id and e.instance_country_id=t.instance_country_id
                   where r.instance_country_id=:tenant and r.status='FAILED' and p.company_id in (:companies)
                     and %s
                     %s) y
             left join (%s) lr on y.is_relief and lr.assignment_id=y.assignment_id and lr.employee_id=y.employee_id
             where y.rn=1 and y.reviewed_at>=:start and y.reviewed_at<:end) x where true""".formatted(IS_RELIEF, CONSOLE_STATUS, HAS_LIVE_SANCTION, VISITOR_GROUP, GROUP_CODES, VISITOR_GROUP, VISITOR_GROUP, IN_RANGE, EXCEPTION_FILTERS,
                com.cajamarca.sgi.comando.operation.NonComplianceResource.lateReliefs(REVIEWED_RELIEFS)) + where
            + com.cajamarca.sgi.comando.operation.ConsoleStateFilter.forVisint(management, visintState, monitoring);
        Query count = em.createNativeQuery("select count(*)" + body);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        Query pageQuery = em.createNativeQuery("select id, company_id, company_name, company_code, client_name, city, point_name" + body
            + " order by " + CLOSED_LAST + ", fact_at desc, id limit :limit offset :offset");
        params.forEach(pageQuery::setParameter);
        pageQuery.setParameter("limit", limit).setParameter("offset", offset);
        List<Object[]> rows = pageQuery.getResultList();
        List<ExceptionRow> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            VisualReview r = VisualReview.findById(row[0]);
            TaskExecution x = TaskExecution.findById(r.taskExecutionId);
            out.add(view(r, x, (UUID) row[1], str(row[2]), str(row[3]), str(row[4]), str(row[5]), str(row[6])));
        }
        return new ConsolePage<>(withIncidents(withLate(out, companies), companies), total);
    }

    /** Revisiones de la fila: la propia primero y, en un relevo, las demás observaciones del mismo relevo. */
    private static List<String> caseReviewIds(ExceptionRow e) {
        List<String> ids = new ArrayList<>(List.of(e.reviewId().toString()));
        if (e.relief() != null) for (ReliefObservation o : e.relief()) if (!ids.contains(o.reviewId().toString())) ids.add(o.reviewId().toString());
        return ids;
    }

    /** Incidente del caso: el de cualquiera de sus revisiones; uno emitido prima sobre un borrador. */
    static com.cajamarca.sgi.comando.operation.LinkedIncident caseIncident(ExceptionRow e, Map<String, com.cajamarca.sgi.comando.operation.LinkedIncident> incidents) {
        var found = caseReviewIds(e).stream().map(incidents::get).filter(Objects::nonNull).toList();
        return found.stream().filter(i -> !"DRAFT".equals(i.status())).findFirst().orElse(found.isEmpty() ? null : found.getFirst());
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
    static final String PENDING_OUT = "id,codes,kind,company_id,company_name,client_name,city,point_name,post_name,employee_name,at,status,module,findings";
    static final String PENDING_UNION = "select r.id::text id,'VIS-'||upper(left(r.id::text,8)) codes,'AUTOMATIC' kind," + PENDING_COLUMNS + " " + PENDING_JOINS
        + " and r.status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE')"
        + " union all select " + PENDING_OUT + " from (select r.id::text id," + GROUP_CODES + " codes,'HUMAN' kind," + PENDING_COLUMNS
        // Del relevo entran también sus fotos ya decididas, para encontrarlo por el código de cualquiera; cuenta si alguna sigue pendiente.
        + ", (r.monitor_decision is null) undecided, row_number() over (partition by " + VISITOR_GROUP + " order by case when r.monitor_decision is null then 0 else 1 end, r.reviewed_at desc, r.id) rn " + PENDING_JOINS
        + " and r.status='FAILED' and (r.monitor_decision is null or " + IS_RELIEF + ") " + EXCEPTION_FILTERS + ") h where rn=1 and undecided"
        + " union all select r.id::text id,'VIS-'||upper(left(r.id::text,8)) codes,'ESCALATED' kind," + PENDING_COLUMNS + " " + PENDING_JOINS + " and r.status='ERROR_FINAL'";
    /**
     * Con texto de búsqueda, el relevo que además se registró tarde se encuentra también por los datos de la tardanza (REV-…, su incidente),
     * igual que en la bandeja; sin texto no hace falta y no se consulta.
     */
    private String pendingUnion(String query, Map<String, Object> params) {
        if (query == null || query.isBlank()) return PENDING_UNION;
        params.putAll(com.cajamarca.sgi.comando.operation.NonComplianceResource.lateReliefParams(em, tenant.instanceCountryId(), Instant.now()));
        return PENDING_UNION.replace("select " + PENDING_OUT + " from (select r.id::text id,",
                "select " + PENDING_OUT.replace("codes,", "concat_ws(' ',codes,late_texts) codes,") + " from (select " + IS_RELIEF + " relief_case, t.assignment_id relief_assignment, t.employee_id relief_employee, r.id::text id,")
            .replace(") h where rn=1", ") h left join (select z.assignment_id late_assignment, z.employee_id late_employee, z.texts late_texts from ("
                + com.cajamarca.sgi.comando.operation.NonComplianceResource.lateReliefs(PENDING_RELIEFS) + ") z) lr on relief_case and late_assignment=relief_assignment and late_employee=relief_employee where rn=1");
    }
    private static final String PENDING_RELIEFS = "select t7.assignment_id from task_execution t7 join visual_review r7 on r7.task_execution_id=t7.id and r7.instance_country_id=t7.instance_country_id"
        + " where r7.instance_country_id=:tenant and r7.status='FAILED' and r7.monitor_decision is null and t7.assignment_id is not null and " + IS_RELIEF.replace("t.", "t7.");
    static final ConsolePage.Filters.Columns PENDING_FILTERS = new ConsolePage.Filters.Columns("company_name", "client_name", "city", "point_name",
        "post_name", "employee_name", "kind", "concat_ws(' ',codes,client_name,point_name,post_name,employee_name,findings)");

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
        List<Object[]> rows = ConsolePage.bind(em.createNativeQuery("select kind,count(*) from (" + pendingUnion(query, params) + ") x where true" + where + " group by kind"), params)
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
        String body = " from (" + pendingUnion(query, params) + ") x where true" + where;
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
                case "ESCALATED" -> str(r[11]) != null && str(r[11]).contains("FAIL_QUALITY")
                    ? "Las fotos no sirven para inspeccionar el porte: requiere gestión."
                    : "VISINT agotó los reintentos sin resultado: requiere gestión.";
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
        VisualReview r = VisualReview.find("id=?1 and instanceCountryId=?2", pendingOf(reviewId, body), tenant.instanceCountryId())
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
        // Relevo: una sola decisión para todas sus observaciones pendientes que el monitorista tenía a la vista.
        if (isRelief(x)) {
            List<UUID> seen = body.seen() == null ? List.of() : body.seen().stream().filter(Objects::nonNull).toList();
            int same = em.createNativeQuery("""
                update visual_review v set monitor_decision=:d, monitor_comment=:c, monitor_by=:by, monitor_role=:role, monitor_at=:at
                from task_execution t
                where t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id
                  and t.group_id=:g and v.instance_country_id=:tenant and v.id<>:id and t.execution_type in (:types)
                  and v.status='FAILED' and v.monitor_decision is null and (:all or v.id in (:seen))
                  and v.validation_type is distinct from 'UNIFORM'
                """).setParameter("d", r.monitorDecision).setParameter("c", r.monitorComment).setParameter("by", r.monitorBy)
                .setParameter("role", r.monitorRole).setParameter("at", r.monitorAt).setParameter("g", x.groupId).setParameter("types", RELIEF_TYPES)
                .setParameter("all", seen.isEmpty()).setParameter("seen", seen.isEmpty() ? List.of(r.id) : seen)
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("id", r.id).executeUpdate();
            if (same > 0) LOG.infof("visint_exception_relief_reviewed relief=%s extra=%d decision=%s", x.groupId, same, decision);
        }
        LOG.infof("visint_exception_reviewed review=%s execution=%s decision=%s by=%s", r.id, x.id, decision, r.monitorBy);
        return reload(r, x, point);
    }

    private ExceptionRow reload(VisualReview r, TaskExecution x, PointEntity point) {
        Object[] c = (Object[]) em.createNativeQuery("select name, code from company where id=:id and instance_country_id=:t")
            .setParameter("id", point.companyId).setParameter("t", tenant.instanceCountryId()).getResultStream().findFirst().orElse(new Object[2]);
        return withLate(List.of(view(r, x, point.companyId, str(c[0]), str(c[1]), point.clientName, point.city, point.name)), Set.of(point.companyId)).getFirst();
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
        List<ReliefObservation> relief = isRelief(x) ? reliefObservations(x.groupId) : null;
        List<DocumentRef> refs = relief != null ? relief.stream().map(o -> new DocumentRef(o.executionId(), o.name())).toList()
            : round == null ? documentRefs(r, x, e.taskName())
            : round.checkpoints().stream().map(c -> new DocumentRef(c.executionId(), c.name())).toList();
        // La ronda se decide completa: pendiente si algún hito falta, no cumple si alguno no cumple, cumple si todos cumplen.
        // El relevo, igual: pendiente si alguna observación falta, no cumple si alguna no cumple.
        List<String> parts = round != null ? round.checkpoints().stream().map(RoundCheckpoint::monitorDecision).toList()
            : relief != null ? relief.stream().map(ReliefObservation::monitorDecision).toList() : null;
        String decision = parts == null ? r.monitorDecision
            : parts.stream().anyMatch(Objects::isNull) ? null
            : parts.contains(VisintExceptionRules.CONFIRMED) ? VisintExceptionRules.CONFIRMED : VisintExceptionRules.DISMISSED;
        // Relevo decidido en dos veces (una foto llegó después): el comentario y el autor son los de la decisión que rige, no los de otra foto.
        ReliefObservation ruling = relief == null || decision == null ? null : relief.stream().filter(o -> decision.equals(o.monitorDecision()) && o.monitorAt() != null)
            .max(Comparator.comparing(ReliefObservation::monitorAt)).orElse(null);
        String comment = ruling == null ? r.monitorComment : ruling.monitorComment(), by = ruling == null ? r.monitorBy : ruling.monitorBy();
        Instant at = ruling == null ? r.monitorAt : ruling.monitorAt();
        String role = ruling == null ? r.monitorRole : VisualReview.<VisualReview>findById(ruling.reviewId()).monitorRole;
        return new ExceptionRow(r.id, x.id, e.module(), r.validationType, e.groupName(), e.taskName(), e.employeeName(), x.executedAt,
            r.reviewedAt, companyId, companyName, companyCode, clientName, city, pointName, e.postName(), r.findings, r.reasonCode,
            r.matchScore, r.matchThreshold != null ? r.matchThreshold : matchSettings.threshold(tenant.instanceCountryId()), r.simulated, r.status,
            decision, comment, monitorName(by), at, role, x.pointId, x.postId, x.employeeId,
            refs.stream().map(DocumentRef::name).toList(), refs, round, relief, consoleStatus(decision, round, r, x), agentObservation(x), observationReason(x), "Efectuado",
            VisintExceptionRules.CONFIRMED.equals(decision) ? sanctionStatus(reviewIds(round, r, x)) : null, null, null);
    }

    /**
     * La revisión r tiene un incidente emitido (no borrador) con una sanción vigente: mismo criterio que {@link #sanctionStatus}
     * con rejectedState de la pantalla («Rechazado con sanción»). Subconsulta sin correlación: se resuelve una sola vez.
     */
    public static final String HAS_LIVE_SANCTION = """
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

    static final Set<String> RELIEF_TYPES = Set.of("RELIEF_STATION_CAPTURED", "RELIEF_FACE_CAPTURED", "RELIEF_UNIFORM_CAPTURED");

    /** Motivo de «(con obs)» de la excepción (ver {@link ExceptionRow#observationReason}). */
    String observationReason(TaskExecution x) {
        String visint = com.cajamarca.sgi.comando.operation.ConsoleStateFilter.VISINT_REJECTED_REASON;
        if (x.groupId == null || !RELIEF_TYPES.contains(x.executionType)) return visint;
        Object reason = em.createNativeQuery("select " + com.cajamarca.sgi.comando.operation.ConsoleStateFilter.reliefReason("cast(:tenant as uuid)", "cast(:grp as uuid)"))
            .setParameter("tenant", x.instanceCountryId.toString()).setParameter("grp", x.groupId.toString())
            .setParameter("lateCoverageGrace", com.cajamarca.sgi.comando.operation.NonComplianceResource.lateCoverageGraceMinutes(em, x.instanceCountryId))
            .getSingleResult();
        return reason == null ? visint : reason + " · " + visint;
    }

    /**
     * Texto de observación que llenó el Agente en la app del Operador: el de la ejecución o, si es una ronda o un ingreso de
     * bitácora, el de cualquiera de sus ejecuciones (y el comentario del ingreso). null si no escribió nada.
     */
    String agentObservation(TaskExecution x) {
        List<?> rows = em.createNativeQuery("""
                select string_agg(distinct o, ' · ') from (
                  select nullif(trim(t.observation),'') o from task_execution t
                   where t.instance_country_id=:tenant and (t.id=:id
                     or (cast(:patrol as uuid) is not null and t.patrol_execution_id=cast(:patrol as uuid))
                     or (cast(:grp as uuid) is not null and t.group_id=cast(:grp as uuid)))
                  union all
                  select nullif(trim(l.comments),'') from operator_logbook_record l
                   where l.instance_country_id=:tenant and l.id=cast(:grp as uuid)
                  union all
                  select %s) s""".formatted(com.cajamarca.sgi.comando.operation.ConsoleStateFilter.inventoryRemarks(":tenant", "cast(:grp as uuid)")))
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
        else if (isRelief(x)) reliefObservations(x.groupId).forEach(o -> ids.add(o.reviewId()));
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

    /** Si la foto pedida ya se decidió pero el relevo tiene otra pendiente a la vista del monitorista, la decisión es para esa. */
    private UUID pendingOf(UUID reviewId, DecisionRequest body) {
        VisualReview r = VisualReview.find("id=?1 and instanceCountryId=?2", reviewId, tenant.instanceCountryId()).firstResult();
        if (r == null || r.monitorDecision == null || body == null || body.seen() == null) return reviewId;
        TaskExecution x = TaskExecution.findById(r.taskExecutionId);
        if (!isRelief(x)) return reviewId;
        return reliefObservations(x.groupId).stream().filter(o -> o.monitorDecision() == null && body.seen().contains(o.reviewId()))
            .map(ReliefObservation::reviewId).findFirst().orElse(reviewId);
    }

    private static boolean isRelief(TaskExecution x) { return x.groupId != null && x.patrolExecutionId == null && RELIEF_TYPES.contains(x.executionType); }

    /** Fotos del relevo que VISINT observó, en el orden puesto, rostro, porte. */
    @SuppressWarnings("unchecked")
    List<ReliefObservation> reliefObservations(UUID relief) {
        List<Object[]> rows = em.createNativeQuery("""
            select v.id, t.id, v.monitor_decision, v.monitor_comment, v.monitor_by, v.monitor_at from visual_review v
            join task_execution t on t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id
            where v.instance_country_id=:tenant and t.group_id=:g and t.execution_type in (:types) and v.status='FAILED'
              and v.validation_type is distinct from 'UNIFORM'
            order by case t.execution_type when 'RELIEF_STATION_CAPTURED' then 0 when 'RELIEF_FACE_CAPTURED' then 1 else 2 end, t.executed_at, t.id
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("g", relief).setParameter("types", RELIEF_TYPES).getResultList();
        List<ReliefObservation> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            VisualReview v = VisualReview.findById(row[0]);
            TaskExecution t = TaskExecution.findById(row[1]);
            String name = ValidationType.UNIFORM.equals(v.validationType) ? "Porte del agente entrante" : operation.row(t).taskName();
            // La decisión sale de la consulta: la entidad ya cargada no ve la actualización masiva de decide().
            out.add(new ReliefObservation(v.id, t.id, v.validationType, name == null || name.isBlank() ? "Foto del relevo" : name, v.reasonCode, v.matchScore,
                v.matchThreshold != null ? v.matchThreshold : matchSettings.threshold(tenant.instanceCountryId()), v.simulated, t.executedAt, v.reviewedAt, str(row[2]), str(row[3]), str(row[4]), instant(row[5])));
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
