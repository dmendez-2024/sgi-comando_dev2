package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** Additive admission of commercial posts; never revises existing shifts or publications. */
@ApplicationScoped
public class NewPostShiftService {
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    @Inject TenantContext tenant;
    @Inject EntityManager em;

    @Transactional
    public void ensureForPoint(PointEntity point) {
        if (point.companyId == null || !"ACTIVE".equalsIgnoreCase(point.status)) return;
        for (PostEntity post : PostEntity.<PostEntity>list(
                "instanceCountryId=?1 and pointId=?2 and upper(commercialStatus)='ACTIVE' order by code",
                tenant.instanceCountryId(), point.id)) ensureForPost(post);
    }

    @Transactional
    public void ensureForPost(PostEntity post) {
        PointEntity point = PointEntity.findById(post.pointId);
        if (point == null || point.companyId == null || !"ACTIVE".equalsIgnoreCase(point.status)
                || !"ACTIVE".equalsIgnoreCase(post.commercialStatus)) return;
        ServiceEntity service = ServiceEntity.findById(point.serviceId);
        if (service == null || !"ACTIVE".equalsIgnoreCase(service.commercialStatus)) return;
        // Serialize repeated admissions for this point, including inbound retries.
        em.lock(point, LockModeType.PESSIMISTIC_WRITE);
        LocalDate today = LocalDate.now(ZONE);
        LocalDate week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<AssignmentPlanEntity> plans = AssignmentPlanEntity.list(
                "instanceCountryId=?1 and companyId=?2 and weekStart>=?3 order by weekStart,id",
                tenant.instanceCountryId(), point.companyId, week);
        Map<LocalDate,AssignmentPlanEntity> byWeek = new LinkedHashMap<>();
        for (AssignmentPlanEntity plan : plans) {
            em.refresh(plan, LockModeType.PESSIMISTIC_WRITE);
            byWeek.put(plan.weekStart, plan);
        }
        // Seed the current week even if the coordinator has not opened it yet.
        byWeek.putIfAbsent(week, null);
        List<PostShiftTemplate> templates = PostShiftTemplate.list(
                "instanceCountryId=?1 and postId=?2 and active=true",
                tenant.instanceCountryId(), post.id);
        for (var entry : byWeek.entrySet()) {
            AssignmentPlanEntity plan = entry.getValue();
            if (plan != null && !Set.of("DRAFT", "PUBLISHED").contains(plan.status)) continue;
            for (int i = 0; i < 7; i++) {
                LocalDate date = entry.getKey().plusDays(i);
                if (date.isBefore(today)) continue;
                for (PostShiftTemplate t : templates) {
                    if ((t.dayMask & (1 << (date.getDayOfWeek().getValue()-1))) == 0
                            || (t.effectiveFromDate != null && date.isBefore(t.effectiveFromDate))) continue;
                    if (ShiftOccurrenceEntity.count("instanceCountryId=?1 and templateId=?2 and localDate=?3 and required=true",
                            tenant.instanceCountryId(), t.id, date) > 0) continue;
                    ShiftOccurrenceEntity shift = new ShiftOccurrenceEntity();
                    shift.instanceCountryId = tenant.instanceCountryId(); shift.postId = post.id;
                    shift.templateId = t.id; shift.localDate = date; shift.shiftCode = t.shiftCode;
                    shift.shiftName = t.shiftName; shift.commercialVersion = t.commercialVersion; shift.required = true;
                    shift.startsAt = date.atTime(t.startTime).atZone(ZONE).toInstant();
                    shift.endsAt = (t.endTime.isAfter(t.startTime) ? date : date.plusDays(1))
                            .atTime(t.endTime).atZone(ZONE).toInstant();
                    shift.persist();
                    if (plan != null) {
                        AssignmentEventEntity event = new AssignmentEventEntity();
                        event.instanceCountryId = tenant.instanceCountryId(); event.assignmentPlanId = plan.id;
                        event.shiftOccurrenceId = shift.id; event.eventType = "SHIFT_CREATED_FOR_NEW_POST";
                        event.actorUsername = "SIC_COM"; event.reason = "Incorporación de puesto con Compañía y horarios";
                        event.payloadJson = "{\"postId\":\"" + post.id + "\",\"effectiveFromDate\":\"" + today + "\"}";
                        event.occurredAt = Instant.now(); event.persist();
                    }
                }
            }
        }
    }
}
