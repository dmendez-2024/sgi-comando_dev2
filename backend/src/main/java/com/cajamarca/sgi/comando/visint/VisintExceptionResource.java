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
                               List<DocumentRef> documentRefs) {}
    public record DocumentRef(UUID executionId, String name) {}
    public record DecisionRequest(String decision, String comment) {}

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
                     r.reviewed_at, row_number() over (partition by %s order by r.reviewed_at desc, r.id) as rn
              from visual_review r
              join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
              join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
              left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
              where r.instance_country_id=:tenant and r.status='FAILED' and p.company_id in (:companies)
                and r.reviewed_at>=:start and r.reviewed_at<:end
                %s) x
            where rn=1
            order by reviewed_at desc limit 300
            """.formatted(VISITOR_GROUP, NOT_VALIDATED_BY_ANOTHER_DOCUMENT)).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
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
     * documentos se listan dentro de ella. Fuera de Bitácora cada revisión es su propia excepción.
     */
    static final String VISITOR_GROUP = "case when r.standard_target_type='LOGBOOK_FIELD' and t.group_id is not null then t.group_id::text else r.id::text end";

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

    static final String CONSOLE_STATUS = """
        case when r.monitor_decision='DISMISSED' then 'DISCARDED'
             when r.monitor_decision='CONFIRMED' then 'CONFIRMED'
             else 'PENDING' end""";
    static final ConsolePage.Filters.Columns FILTER_COLUMNS =
        new ConsolePage.Filters.Columns("company_name", "client_name", "city", "point_name",
            "post_name", "coalesce(nullif(employee_name,''),'Agente sin ficha')", "console_status",
            "concat_ws(' ','VIS-'||upper(left(id::text,8)),client_name,point_name,post_name,coalesce(nullif(employee_name,''),'Agente sin ficha'),findings)");

    /**
     * Página de Excepciones VISINT con el total real (sin el tope de 300 del listado), con los filtros de la Consola.
     * Ordena por la fecha que muestra la pantalla (decisión del monitorista o, si no hay, revisión de VISINT).
     */
    @GET @Path("/page")
    @SuppressWarnings("unchecked")
    public ConsolePage<ExceptionRow> page(
            @QueryParam("from") String from, @QueryParam("to") String to,
            @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
            @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
            @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
            @QueryParam("responsible") String responsible, @QueryParam("status") String status) {
        ConsolePage.checkWindow(offset, limit);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        LocalDate end = parse(to, LocalDate.now(ZONE));
        LocalDate start = parse(from, end.minusDays(30));
        if (end.isBefore(start)) throw new BadRequestException("La fecha fin no puede ser menor que la fecha inicio.");
        if (start.plusYears(1).isBefore(end)) throw new BadRequestException("El período consultado no puede ser mayor a 1 año.");
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        Map<String, Object> params = new LinkedHashMap<>();
        String where = ConsolePage.Filters
            .of(query, company, client, city, point, post, responsible, status).where(FILTER_COLUMNS, params);
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        params.put("start", start.atStartOfDay(ZONE).toInstant()); params.put("end", end.plusDays(1).atStartOfDay(ZONE).toInstant());
        String body = " " + """
             from (select r.id, p.company_id, co.name as company_name, co.code as company_code, p.client_name, p.city,
                          p.name as point_name, po.name as post_name, coalesce(e.full_name,t.username) as employee_name,
                          r.findings, r.reviewed_at, r.monitor_at, %s as console_status,
                          row_number() over (partition by %s order by r.reviewed_at desc, r.id) as rn
                   from visual_review r
                   join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
                   join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
                   left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
                   left join post po on po.id=t.post_id and po.instance_country_id=t.instance_country_id
                   left join employee_operational_snapshot e on e.employee_id=t.employee_id and e.instance_country_id=t.instance_country_id
                   where r.instance_country_id=:tenant and r.status='FAILED' and p.company_id in (:companies)
                     and r.reviewed_at>=:start and r.reviewed_at<:end
                     %s) x
             where rn=1""".formatted(CONSOLE_STATUS, VISITOR_GROUP, NOT_VALIDATED_BY_ANOTHER_DOCUMENT) + where;
        Query count = em.createNativeQuery("select count(*)" + body);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        Query pageQuery = em.createNativeQuery("select id, company_id, company_name, company_code, client_name, city, point_name" + body
            + " order by coalesce(monitor_at,reviewed_at) desc, id limit :limit offset :offset");
        params.forEach(pageQuery::setParameter);
        pageQuery.setParameter("limit", limit).setParameter("offset", offset);
        List<Object[]> rows = pageQuery.getResultList();
        List<ExceptionRow> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            VisualReview r = VisualReview.findById(row[0]);
            TaskExecution x = TaskExecution.findById(r.taskExecutionId);
            out.add(view(r, x, (UUID) row[1], str(row[2]), str(row[3]), str(row[4]), str(row[5]), str(row[6])));
        }
        return new ConsolePage<>(out, total);
    }

    /** Decisión del monitorista: CONFIRMED (no cumple, con la acción correctiva) o DISMISSED (sí cumple, con el motivo). */
    @POST @Path("/{reviewId}/decision")
    @RolesAllowed({"MONITOR", "COORDINADOR_COMPANIA", "ASISTENTE_COORDINACION"})
    @Transactional
    public ExceptionRow decide(@PathParam("reviewId") UUID reviewId, DecisionRequest body) {
        String decision = VisintExceptionRules.decision(body == null ? null : body.decision());
        String comment = VisintExceptionRules.comment(decision, body == null ? null : body.comment());
        VisualReview r = VisualReview.find("id=?1 and instanceCountryId=?2", reviewId, tenant.instanceCountryId())
            .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (r == null) throw new NotFoundException("Excepción de VISINT no encontrada.");
        TaskExecution x = TaskExecution.findById(r.taskExecutionId);
        PointEntity point = PointEntity.find("id=?1 and instanceCountryId=?2", x.pointId, tenant.instanceCountryId()).firstResult();
        if (point == null) throw new NotFoundException("Punto no encontrado.");
        scope.requireCompanyForCompanyRoles(point.companyId);
        if (!"FAILED".equals(r.status)) throw new ClientErrorException("Solo se revisan las ejecuciones que VISINT marcó como no cumple.", 409);
        if (r.monitorDecision != null) {
            if (r.monitorDecision.equals(decision)) return reload(r, x, point);
            throw new ClientErrorException("La excepción ya fue revisada por " + r.monitorBy + ".", 409);
        }
        r.monitorDecision = decision;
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
        LOG.infof("visint_exception_reviewed review=%s execution=%s decision=%s by=%s", r.id, x.id, decision, r.monitorBy);
        return reload(r, x, point);
    }

    private ExceptionRow reload(VisualReview r, TaskExecution x, PointEntity point) {
        Object[] c = (Object[]) em.createNativeQuery("select name, code from company where id=:id and instance_country_id=:t")
            .setParameter("id", point.companyId).setParameter("t", tenant.instanceCountryId()).getResultStream().findFirst().orElse(new Object[2]);
        return view(r, x, point.companyId, str(c[0]), str(c[1]), point.clientName, point.city, point.name);
    }

    private ExceptionRow view(VisualReview r, TaskExecution x, UUID companyId, String companyName, String companyCode,
                              String clientName, String city, String pointName) {
        OperationResource.ExecutionRow e = operation.row(x);
        List<DocumentRef> refs = documentRefs(r, x, e.taskName());
        return new ExceptionRow(r.id, x.id, e.module(), r.validationType, e.groupName(), e.taskName(), e.employeeName(), x.executedAt,
            r.reviewedAt, companyId, companyName, companyCode, clientName, city, pointName, e.postName(), r.findings, r.reasonCode,
            r.matchScore, r.matchThreshold != null ? r.matchThreshold : matchSettings.threshold(tenant.instanceCountryId()), r.simulated, r.status,
            r.monitorDecision, r.monitorComment, r.monitorBy, r.monitorAt, x.pointId, x.postId, x.employeeId,
            refs.stream().map(DocumentRef::name).toList(), refs);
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
