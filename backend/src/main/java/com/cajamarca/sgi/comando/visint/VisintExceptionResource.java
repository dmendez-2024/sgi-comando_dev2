package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.execution.TaskExecution;
import com.cajamarca.sgi.comando.operation.OperationResource;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.config.inject.ConfigProperty;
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
    @ConfigProperty(name = "sgi.visint.match-threshold", defaultValue = "0.8") double defaultThreshold;

    public record ExceptionRow(UUID reviewId, UUID executionId, String module, String validationType, String groupName, String taskName,
                               String employeeName, Instant executedAt, Instant reviewedAt, UUID companyId, String companyName, String companyCode,
                               String clientName, String city, String pointName, String postName, String findings, String reasonCode,
                               Double matchScore, double matchThreshold, boolean simulated, String status, String monitorDecision,
                               String monitorComment, String monitorBy, Instant monitorAt,
                               UUID pointId, UUID postId, UUID employeeId) {}
    public record DecisionRequest(String decision, String comment) {}

    /** Excepciones dentro del alcance del usuario, de la más reciente a la más antigua (por defecto, los últimos 30 días). */
    @GET
    @SuppressWarnings("unchecked")
    public List<ExceptionRow> list(@QueryParam("from") String from, @QueryParam("to") String to) {
        Set<UUID> companies = scope.allowedCompanyIds();
        if (companies.isEmpty()) return List.of();
        LocalDate end = parse(to, LocalDate.now(ZONE));
        LocalDate start = parse(from, end.minusDays(30));
        if (end.isBefore(start)) throw new BadRequestException("La fecha fin no puede ser menor que la fecha inicio.");
        if (start.plusYears(1).isBefore(end)) throw new BadRequestException("El período consultado no puede ser mayor a 1 año.");
        List<Object[]> rows = em.createNativeQuery("""
            select r.id, p.company_id, co.name, co.code, p.client_name, p.city, p.name
            from visual_review r
            join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
            join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
            left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
            where r.instance_country_id=:tenant and r.status='FAILED' and p.company_id in (:companies)
              and r.reviewed_at>=:start and r.reviewed_at<:end
            order by r.reviewed_at desc limit 300
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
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
        scope.requireCompany(point.companyId);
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
        return new ExceptionRow(r.id, x.id, e.module(), r.validationType, e.groupName(), e.taskName(), e.employeeName(), x.executedAt,
            r.reviewedAt, companyId, companyName, companyCode, clientName, city, pointName, e.postName(), r.findings, r.reasonCode,
            r.matchScore, r.matchThreshold != null ? r.matchThreshold : defaultThreshold, r.simulated, r.status,
            r.monitorDecision, r.monitorComment, r.monitorBy, r.monitorAt, x.pointId, x.postId, x.employeeId);
    }

    private static LocalDate parse(String value, LocalDate fallback) {
        if (value == null || value.isBlank()) return fallback;
        try { return LocalDate.parse(value.trim()); }
        catch (DateTimeException e) { throw new BadRequestException("Fecha inválida: " + value); }
    }
    private static String str(Object v) { return v == null ? null : v.toString(); }
}
