package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.coordination.SupervisionRoute;
import com.cajamarca.sgi.comando.coordination.SupervisionRoutePoint;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** Admit active coordination posts from today without rewriting published assignments. */
@ApplicationScoped
public class CoordinationPostShiftService {
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    @Inject TenantContext tenant;
    @Inject EntityManager em;

    @Transactional
    public void ensureForPost(CoordinationPost post) {
        if (!"ACTIVE".equals(post.status) || post.companyId == null) return;
        em.lock(post, LockModeType.PESSIMISTIC_WRITE);
        SupervisionRoute route = null;
        if ("SUPERVISION".equals(post.postType)) {
            route = SupervisionRoute.find("instanceCountryId=?1 and coordinationPostId=?2 and status='ACTIVE' order by versionNo desc",
                    tenant.instanceCountryId(), post.id).firstResult();
            if (route == null || SupervisionRoutePoint.count("instanceCountryId=?1 and routeId=?2",
                    tenant.instanceCountryId(), route.id) == 0) return;
        }
        LocalDate today = LocalDate.now(ZONE);
        LocalDate week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<AssignmentPlanEntity> plans = AssignmentPlanEntity.list(
                "instanceCountryId=?1 and companyId=?2 and weekStart>=?3 order by weekStart,id",
                tenant.instanceCountryId(), post.companyId, week);
        Map<LocalDate,AssignmentPlanEntity> byWeek = new LinkedHashMap<>();
        for (AssignmentPlanEntity plan : plans) {
            em.refresh(plan, LockModeType.PESSIMISTIC_WRITE);
            byWeek.put(plan.weekStart, plan);
        }
        byWeek.putIfAbsent(week, null);
        int turnCount = "24/7".equals(post.format) ? 2 : 1;
        for (var entry : byWeek.entrySet()) {
            AssignmentPlanEntity plan = entry.getValue();
            if (plan != null && !Set.of("DRAFT", "PUBLISHED").contains(plan.status)) continue;
            for (int i = 0; i < 7; i++) {
                LocalDate date = entry.getKey().plusDays(i);
                if (date.isBefore(today) || (post.dayMask & (1 << (date.getDayOfWeek().getValue()-1))) == 0) continue;
                for (int turn = 0; turn < turnCount; turn++) {
                    String code = "T" + (turn+1);
                    if (ShiftOccurrenceEntity.count("instanceCountryId=?1 and coordinationPostId=?2 and localDate=?3 and shiftCode=?4",
                            tenant.instanceCountryId(), post.id, date, code) > 0) continue;
                    LocalTime start = post.shiftStartTime.plusHours(12L*turn), end = start.plusHours(12);
                    ShiftOccurrenceEntity shift = new ShiftOccurrenceEntity();
                    shift.instanceCountryId = tenant.instanceCountryId(); shift.coordinationPostId = post.id;
                    shift.localDate = date; shift.shiftCode = code; shift.required = true;
                    shift.shiftName = turnCount == 1 ? "Turno operativo" : turn == 0 ? "Turno 1 (Día)" : "Turno 2 (Noche)";
                    shift.commercialVersion = "COO:" + post.rotation;
                    shift.startsAt = date.atTime(start).atZone(ZONE).toInstant();
                    shift.endsAt = (end.isAfter(start) ? date : date.plusDays(1)).atTime(end).atZone(ZONE).toInstant();
                    if (route != null && plan != null && "PUBLISHED".equals(plan.status)) shift.supervisionRouteId = route.id;
                    shift.persist();
                    if (plan != null) {
                        AssignmentEventEntity event = new AssignmentEventEntity();
                        event.instanceCountryId = tenant.instanceCountryId(); event.assignmentPlanId = plan.id;
                        event.shiftOccurrenceId = shift.id; event.eventType = "SHIFT_CREATED_FOR_COORDINATION_POST";
                        event.actorUsername = post.updatedByUsername; event.reason = "Incorporación de puesto activo de Coordinación";
                        event.payloadJson = "{\"coordinationPostId\":\"" + post.id + "\",\"effectiveFromDate\":\"" + today + "\"}";
                        event.occurredAt = Instant.now(); event.persist();
                    }
                }
            }
        }
    }
}
