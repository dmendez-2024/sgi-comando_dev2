package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Internal write seam for approved absence/coverage integrations; it is not exposed to browsers. */
@ApplicationScoped
public class ReportingCoverageEvidenceService {
    @Inject EntityManager em;
    @Inject TenantContext tenant;

    public record Evidence(UUID shiftOccurrenceId,UUID assignmentId,Instant absenceConfirmedAt,
                           Instant uncoveredFrom,Instant uncoveredTo,UUID replacementReliefEventId,
                           boolean criticalPost,String sourceType,String sourceEventId,String sourcePayloadHash) {}

    @Transactional
    public ReportingCoverageEvent record(Evidence evidence) {
        validate(evidence);
        Object[] target=target(evidence.shiftOccurrenceId());
        if(evidence.assignmentId()!=null&&!assignmentMatches(evidence.assignmentId(),evidence.shiftOccurrenceId()))
            throw new BadRequestException("La asignación no corresponde al turno de la evidencia de cobertura");
        if(evidence.replacementReliefEventId()!=null&&!reliefMatches(evidence.replacementReliefEventId(),evidence.shiftOccurrenceId()))
            throw new BadRequestException("El relevo no corresponde al turno de la evidencia de cobertura");
        ReportingCoverageEvent event=ReportingCoverageEvent.find(
            "instanceCountryId=?1 and sourceType=?2 and sourceEventId=?3",
            tenant.instanceCountryId(),evidence.sourceType().trim(),evidence.sourceEventId().trim()).firstResult();
        if(event==null){event=new ReportingCoverageEvent();event.instanceCountryId=tenant.instanceCountryId();}
        event.companyId=(UUID)target[0];event.pointId=(UUID)target[1];event.postId=(UUID)target[2];
        event.shiftOccurrenceId=evidence.shiftOccurrenceId();event.assignmentId=evidence.assignmentId();
        event.absenceConfirmed=evidence.absenceConfirmedAt()!=null;event.absenceConfirmedAt=evidence.absenceConfirmedAt();
        event.uncoveredFrom=evidence.uncoveredFrom();event.uncoveredTo=evidence.uncoveredTo();
        event.replacementReliefEventId=evidence.replacementReliefEventId();event.criticalPost=evidence.criticalPost();
        event.sourceType=evidence.sourceType().trim();event.sourceEventId=evidence.sourceEventId().trim();
        event.sourcePayloadHash=blank(evidence.sourcePayloadHash())?null:evidence.sourcePayloadHash().trim();
        if(!event.isPersistent())event.persist();
        return event;
    }

    /** Closes an effective absence only when the incoming agent records the physical relief. */
    @Transactional
    public int closeByRelief(UUID shiftOccurrenceId, UUID reliefEventId, Instant executedAt) {
        if (shiftOccurrenceId == null || reliefEventId == null || executedAt == null)
            throw new BadRequestException("Turno, relevo y fecha de ejecución son obligatorios");
        if (!reliefMatches(reliefEventId, shiftOccurrenceId))
            throw new BadRequestException("El relevo no corresponde al turno de la evidencia de cobertura");
        List<ReportingCoverageEvent> open = ReportingCoverageEvent.list(
            "instanceCountryId=?1 and shiftOccurrenceId=?2 and absenceConfirmed=true and uncoveredTo is null",
            tenant.instanceCountryId(), shiftOccurrenceId);
        int closed = 0;
        for (ReportingCoverageEvent event : open) {
            // Un relevo del reemplazo desde T-10 resuelve el falto, misma apertura que el TPR. uncovered_to no queda antes
            // del inicio del turno, así el tiempo sin cobertura de los reportes no puede ser negativo; el TPR usa la hora
            // de ejecución del relevo (replacement_relief_event_id), no uncovered_to.
            if (executedAt.isBefore(event.uncoveredFrom.minusSeconds(600))) continue;
            event.uncoveredTo = executedAt.isBefore(event.uncoveredFrom) ? event.uncoveredFrom : executedAt;
            event.replacementReliefEventId = reliefEventId;
            closed++;
        }
        return closed;
    }

    private Object[] target(UUID shift) {
        var rows=em.createNativeQuery("""
            select p.company_id,p.id,po.id from shift_occurrence s
            join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
            where s.id=:shift and s.instance_country_id=:tenant and s.required=true
            """).setParameter("shift",shift).setParameter("tenant",tenant.instanceCountryId()).getResultList();
        if(rows.isEmpty())throw new BadRequestException("Turno operativo requerido no encontrado");
        return (Object[])rows.get(0);
    }
    private boolean assignmentMatches(UUID assignment,UUID shift) {
        return !em.createNativeQuery("select 1 from operational_assignment where id=:id and instance_country_id=:tenant and shift_occurrence_id=:shift and status<>'REMOVED'")
            .setParameter("id",assignment).setParameter("tenant",tenant.instanceCountryId()).setParameter("shift",shift).setMaxResults(1).getResultList().isEmpty();
    }
    private boolean reliefMatches(UUID relief,UUID shift) {
        return !em.createNativeQuery("select 1 from relief_event where id=:id and instance_country_id=:tenant and shift_occurrence_id=:shift")
            .setParameter("id",relief).setParameter("tenant",tenant.instanceCountryId()).setParameter("shift",shift).setMaxResults(1).getResultList().isEmpty();
    }
    private static void validate(Evidence evidence) {
        if(evidence==null||evidence.shiftOccurrenceId()==null||evidence.uncoveredFrom()==null||blank(evidence.sourceType())||blank(evidence.sourceEventId()))
            throw new BadRequestException("Turno, inicio de cobertura, tipo y evento fuente son obligatorios");
        if(evidence.uncoveredTo()!=null&&evidence.uncoveredTo().isBefore(evidence.uncoveredFrom()))
            throw new BadRequestException("El final del intervalo no puede ser anterior al inicio");
        if(evidence.replacementReliefEventId()!=null&&evidence.uncoveredTo()==null)
            throw new BadRequestException("Un relevo de reemplazo requiere el cierre del intervalo");
    }
    private static boolean blank(String value){return value==null||value.isBlank();}
}
