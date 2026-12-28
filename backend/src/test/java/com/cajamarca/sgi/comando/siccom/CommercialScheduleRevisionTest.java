package com.cajamarca.sgi.comando.siccom;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.operations.*;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.cajamarca.sgi.comando.siccom.SicComCommercialCatalogService.*;

@QuarkusTest
class CommercialScheduleRevisionTest {
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    @Inject SicComCommercialCatalogService catalog;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject AssignmentResource assignments;
    @Inject NewPostShiftService newPostShifts;
    @Inject com.fasterxml.jackson.databind.ObjectMapper mapper;

    /** Payload real recibido de CRM el 21/12/2026: trae "name" (no se guarda) y el bloque "cca". */
    @Test @TestTransaction
    void ccaBlockFromCrmIsStoredAndBecomesTheCycleUsedByAssignments() throws Exception {
        Fixture f=fixture();
        RotationInput rotation=mapper.readValue("""
            {"code":"6-2","cycleLengthDays":8,"name":"Clásica",
             "cca":{"status":"verified_template","cycleDays":16,"restartDay":17,"roles":3,"policy":"alternancia"}}
            """,RotationInput.class);

        catalog.apply(update(f,"12/7",rotation,day("07:00","19:00",127),night()),"cca");
        em.flush();

        PostPlanningCycleSnapshot cycle=PostPlanningCycleSnapshot.find("postId=?1",f.post.id).firstResult();
        assertEquals("6-2",cycle.rotationCode); assertEquals(8,cycle.cycleLengthDays);
        assertEquals("verified_template",cycle.ccaStatus); assertEquals(16,cycle.ccaCycleDays);
        assertEquals(17,cycle.ccaRestartDay); assertEquals(3,cycle.ccaRoles); assertEquals("alternancia",cycle.ccaPolicy);
        assertEquals(16,cycle.effectiveCycleDays());

        // Un catálogo posterior sin cca vuelve al ciclo base: el snapshot refleja lo último recibido.
        catalog.apply(update(f,"12/7",new RotationInput("6-2",8),day("07:00","19:00",127),night()),"sin-cca");
        em.flush();
        assertNull(cycle.ccaCycleDays); assertNull(cycle.ccaStatus); assertNull(cycle.ccaRestartDay);
        assertEquals(8,cycle.effectiveCycleDays());
    }

    /** Valores reales según CRM: un 6-2 abierto en 24/7 sale virtual_pool y policy es un texto de 43 caracteres. */
    @Test @TestTransaction
    void virtualPoolCcaWithTheRealPolicyTextIsStoredAndSetsTheCycle() throws Exception {
        Fixture f=fixture();
        RotationInput rotation=mapper.readValue("""
            {"code":"6-2","cycleLengthDays":8,"name":"Clásica",
             "cca":{"status":"virtual_pool","cycleDays":16,"restartDay":17,"roles":3,
                    "policy":"Alternancia de franjas después del descanso"}}
            """,RotationInput.class);

        catalog.apply(update(f,"12/7",rotation,day("07:00","19:00",127),night()),"cca-virtual-pool");
        em.flush();

        PostPlanningCycleSnapshot cycle=PostPlanningCycleSnapshot.find("postId=?1",f.post.id).firstResult();
        assertEquals("virtual_pool",cycle.ccaStatus);
        assertEquals("Alternancia de franjas después del descanso",cycle.ccaPolicy);
        assertEquals(16,cycle.effectiveCycleDays());
    }

    /** Un cca pending solo trae status y reason: no debe hacer fallar el catálogo y el Puesto sigue en su ciclo base. */
    @Test @TestTransaction
    void pendingCcaIsAcceptedStoredAndKeepsTheBaseCycle() throws Exception {
        Fixture f=fixture();
        RotationInput rotation=mapper.readValue("""
            {"code":"6-2","cycleLengthDays":8,"name":"Clásica",
             "cca":{"status":"pending","reason":"Turnos simultáneos: se requiere el motor de SGI"}}
            """,RotationInput.class);

        catalog.apply(update(f,"12/7",rotation,day("07:00","19:00",127),night()),"cca-pending");
        em.flush();

        PostPlanningCycleSnapshot cycle=PostPlanningCycleSnapshot.find("postId=?1",f.post.id).firstResult();
        assertEquals("pending",cycle.ccaStatus);
        assertEquals("Turnos simultáneos: se requiere el motor de SGI",cycle.ccaReason);
        assertNull(cycle.ccaCycleDays); assertNull(cycle.ccaRestartDay);
        assertEquals(8,cycle.effectiveCycleDays());
    }

    @Test @TestTransaction
    void ccaWithRestartDayDifferentFromCycleDaysPlusOneIsRejected() {
        Fixture f=fixture();
        RotationInput rotation=new RotationInput("6-2",8,new CcaInput("verified_template",16,18,3,"Franja fija",null));
        CatalogException error=assertThrows(CatalogException.class,
            ()->catalog.apply(update(f,"12/7",rotation,day("07:00","19:00",127),night()),"cca-restart"));
        assertEquals(422,error.status());
        assertTrue(error.getMessage().contains("restartDay"));
    }

    @Test @TestTransaction
    void ccaWithCycleDaysOutOfRangeIsRejected() {
        Fixture f=fixture();
        RotationInput rotation=new RotationInput("6-2",8,new CcaInput("verified_template",0,null,3,"Franja fija",null));
        CatalogException error=assertThrows(CatalogException.class,
            ()->catalog.apply(update(f,"12/7",rotation,day("07:00","19:00",127),night()),"cca-cycle"));
        assertEquals(422,error.status());
        assertTrue(error.getMessage().contains("cycleDays"));
    }

    @Test @TestTransaction
    void revisesAssignedPublishedWeeksPreservesTodayNightAndOriginalEvidence() throws Exception {
        Fixture f = fixture();
        LocalDate today = LocalDate.now(ZONE);
        ShiftOccurrenceEntity yesterday = occurrence(f, today.minusDays(1), "DAY");
        ShiftOccurrenceEntity current = occurrence(f, today, "DAY");
        ShiftOccurrenceEntity overnight = occurrence(f, today, "NIGHT");
        List<ShiftOccurrenceEntity> future = List.of(occurrence(f, today.plusDays(1), "DAY"),
            occurrence(f, today.plusDays(8), "DAY"), occurrence(f, today.plusDays(15), "DAY"));
        ShiftOccurrenceEntity unaffected = occurrence(f, today.plusDays(1), "NIGHT");
        PointResponsibilityEntity todayResponsible = new PointResponsibilityEntity();
        todayResponsible.instanceCountryId = tenant.instanceCountryId();
        todayResponsible.assignmentPlanId = f.plans.getFirst().id; todayResponsible.pointId = f.point.id;
        todayResponsible.startsAt = overnight.startsAt; todayResponsible.endsAt = overnight.endsAt;
        todayResponsible.employeeId = f.employee; todayResponsible.selectedAt = Instant.now();
        todayResponsible.selectedBy = "original-coordinator"; todayResponsible.persist();
        var published = new HashMap<UUID,String>();
        for (AssignmentPlanEntity plan : f.plans) published.put(plan.id, plan.publishedSnapshotJson);
        CatalogEventRequest event = update(f, "12/7", new RotationInput("7-0",7), day("08:00","20:00",127), night());
        catalog.apply(event, "test"); em.flush();
        assertTrue(yesterday.required); assertTrue(current.required); assertTrue(overnight.required);
        assertEquals("PUBLISHED", assignment(current).status);
        assertEquals("PUBLISHED", assignment(overnight).status);
        assertEquals("PUBLISHED", assignment(unaffected).status);
        assertTrue(unaffected.required);
        assertEquals(f.employee, todayResponsible.employeeId);
        assertEquals("original-coordinator", todayResponsible.selectedBy);
        for (ShiftOccurrenceEntity old : future) {
            assertFalse(old.required);
            assertEquals("REMOVED", assignment(old).status);
            assertEquals(f.employee, assignment(old).employeeId);
            assertEquals(LocalTime.of(7,0), old.startsAt.atZone(ZONE).toLocalTime());
            ShiftOccurrenceEntity next = active(f, old.localDate, "DAY");
            assertNotEquals(old.id,next.id);
            assertEquals(LocalTime.of(8,0),next.startsAt.atZone(ZONE).toLocalTime());
            assertEquals(0,OperationalAssignmentEntity.count("shiftOccurrenceId=?1 and status<>'REMOVED'",next.id));
            AssignmentEventEntity audit = AssignmentEventEntity.find("assignmentId=?1 and eventType=?2",
                assignment(old).id,"ASSIGNMENT_RELEASED_FOR_COMMERCIAL_CHANGE").firstResult();
            assertNotNull(audit); assertEquals(f.employee,audit.originalEmployeeId);
            assertTrue(audit.payloadJson.contains(old.startsAt.toString()));
            assertTrue(audit.payloadJson.contains(event.eventId()));
        }
        for (AssignmentPlanEntity plan : f.plans) {
            assertEquals(published.get(plan.id),plan.publishedSnapshotJson);
            assertEquals("PUBLISHED",plan.status);
            assertEquals(14,plan.publishedAssignedShifts);
            var method=AssignmentResource.class.getDeclaredMethod("planShifts",AssignmentPlanEntity.class);
            method.setAccessible(true);
            @SuppressWarnings("unchecked") List<ShiftOccurrenceEntity> visible = (List<ShiftOccurrenceEntity>)
                method.invoke(io.quarkus.arc.ClientProxy.unwrap(assignments),plan);
            assertTrue(visible.stream().allMatch(s -> s.required));
            assertTrue(future.stream().noneMatch(visible::contains));
            materialize(f, plan.weekStart);
        }
        assertEquals(1,ShiftOccurrenceEntity.count("postId=?1 and localDate=?2 and shiftCode='DAY' and required=true",f.post.id,today));
        assertEquals(current.id,active(f,today,"DAY").id);
        long historyCount = AssignmentEventEntity.count("reason=?1","Actualización comercial de turno/horario");
        catalog.apply(event,"retry"); em.flush();
        assertEquals(historyCount,AssignmentEventEntity.count("reason=?1","Actualización comercial de turno/horario"));
        // An identical schedule with a new event/version must not release newly assigned personnel.
        ShiftOccurrenceEntity next = active(f,today.plusDays(1),"DAY");
        OperationalAssignmentEntity reassigned = assign(f,next);
        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),day("08:00","20:00",127),night()),"same-hours");
        assertEquals("PUBLISHED",reassigned.status);
    }

    @Test @TestTransaction
    void removedAndNewTurnsKeepHistoryAndCannotMaterializeToday() throws Exception {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        ShiftOccurrenceEntity current=occurrence(f,today,"DAY");
        ShiftOccurrenceEntity old=occurrence(f,today.plusDays(1),"DAY");
        ShiftOccurrenceEntity night=occurrence(f,today.plusDays(1),"NIGHT");
        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),
            new ShiftInput("NEW","Nuevo",LocalTime.of(9,0),LocalTime.of(21,0),127,true), night()),"replace");
        em.flush();
        assertFalse(old.required); assertEquals("REMOVED",assignment(old).status);
        assertTrue(night.required); assertEquals("PUBLISHED",assignment(night).status);
        assertNotNull(active(f,today.plusDays(1),"NEW"));
        materialize(f,today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
        assertTrue(current.required); assertEquals("PUBLISHED",assignment(current).status);
        assertEquals(0,ShiftOccurrenceEntity.count("postId=?1 and localDate<=?2 and shiftCode='NEW'",f.post.id,today));
        assertNotNull(ShiftOccurrenceEntity.findById(old.id));
    }

    @Test @TestTransaction
    void changingOnlyTheCodeKeepsFutureAssignmentsAndReassignments() {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        ShiftOccurrenceEntity current=occurrence(f,today,"DAY");
        ShiftOccurrenceEntity future=occurrence(f,today.plusDays(1),"DAY");
        OperationalAssignmentEntity reassignment=assignment(future);
        reassignment.actualEmployeeId=UUID.randomUUID(); reassignment.status="REASSIGNED";
        ShiftInput renamedDay=new ShiftInput("D08","Diurno",LocalTime.of(7,0),LocalTime.of(19,0),127,true);

        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),renamedDay,night()),"code-only");
        em.flush();

        assertEquals("DAY",current.shiftCode, "El turno actual conserva su código histórico.");
        assertNotNull(PostShiftTemplate.find("postId=?1 and shiftCode='D08' and active=true",f.post.id).firstResult());
        ShiftOccurrenceEntity retained=active(f,future.localDate,"D08");
        assertNotNull(retained); assertEquals(future.id,retained.id);
        assertEquals("REASSIGNED",assignment(retained).status);
        assertEquals(reassignment.id,assignment(retained).id);
        assertEquals(0,AssignmentEventEntity.count("shiftOccurrenceId=?1 and eventType='ASSIGNMENT_RELEASED_FOR_COMMERCIAL_CHANGE'",future.id));
        assertEquals(1,ShiftOccurrenceEntity.count("postId=?1 and localDate=?2 and required=true and shiftCode='D08'",f.post.id,future.localDate));
    }

    @Test @TestTransaction
    void changingOnlyRotationKeepsFutureAssignmentsWhenCalendarIsUnchanged() {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        ShiftOccurrenceEntity future=occurrence(f,today.plusDays(1),"DAY");

        catalog.apply(update(f,"12/7",new RotationInput("CLASICA",8),day("07:00","19:00",127),night()),"rotation-only");
        em.flush();

        assertTrue(future.required); assertEquals("PUBLISHED",assignment(future).status);
        assertEquals(future.id,active(f,future.localDate,"DAY").id);
        PostPlanningCycleSnapshot cycle=PostPlanningCycleSnapshot.find("postId=?1",f.post.id).firstResult();
        assertEquals("CLASICA",cycle.rotationCode); assertEquals(8,cycle.cycleLengthDays);
        assertEquals(0,AssignmentEventEntity.count("shiftOccurrenceId=?1 and eventType='ASSIGNMENT_RELEASED_FOR_COMMERCIAL_CHANGE'",future.id));
    }

    @Test @TestTransaction
    void changedOperatingDaysReleaseTheAffectedTemplateAndKeepEveryOriginalRow() {
        Fixture f=fixture(); LocalDate tomorrow=LocalDate.now(ZONE).plusDays(1);
        LocalDate following=tomorrow.plusDays(1);
        ShiftOccurrenceEntity removed=occurrence(f,tomorrow,"DAY");
        ShiftOccurrenceEntity retained=occurrence(f,following,"DAY");
        int mask=127 & ~(1 << (tomorrow.getDayOfWeek().getValue()-1));
        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),day("07:00","19:00",mask),night()),"days");
        em.flush();
        assertFalse(removed.required); assertEquals("REMOVED",assignment(removed).status);
        assertEquals(0,ShiftOccurrenceEntity.count("postId=?1 and localDate=?2 and shiftCode='DAY' and required=true",f.post.id,tomorrow));
        assertFalse(retained.required); assertEquals("REMOVED",assignment(retained).status);
        assertNotEquals(retained.id,active(f,following,"DAY").id);
        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),day("07:00","19:00",127),night()),"restore");
        assertNotNull(active(f,tomorrow,"DAY"));
        assertEquals("REMOVED",assignment(removed).status);
    }

    @Test @TestTransaction
    void weekdayChangeIsVisibleImmediatelyAcrossPublishedWeeksWithoutAdvancingTheDay() throws Exception {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        LocalDate removedDate=today.plusDays(1),addedDate=today.plusDays(3);
        int oldMask=127 & ~(1 << (addedDate.getDayOfWeek().getValue()-1));
        int newMask=127 & ~(1 << (removedDate.getDayOfWeek().getValue()-1));
        PostShiftTemplate template=PostShiftTemplate.find("postId=?1 and shiftCode='DAY'",f.post.id).firstResult();
        template.dayMask=oldMask;
        ShiftOccurrenceEntity current=occurrence(f,today,"DAY");
        List<ShiftOccurrenceEntity> removed=new ArrayList<>();
        for(int week=0;week<3;week++)removed.add(occurrence(f,removedDate.plusWeeks(week),"DAY"));
        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),day("07:00","19:00",newMask),night()),"weekday-now");
        em.flush();
        assertTrue(current.required); assertEquals("PUBLISHED",assignment(current).status);
        var method=AssignmentResource.class.getDeclaredMethod("planShifts",AssignmentPlanEntity.class);
        method.setAccessible(true);
        for(int week=0;week<3;week++) {
            assertFalse(removed.get(week).required);
            assertEquals("REMOVED",assignment(removed.get(week)).status);
            ShiftOccurrenceEntity added=active(f,addedDate.plusWeeks(week),"DAY");
            assertNotNull(added);
            assertEquals(0,OperationalAssignmentEntity.count("shiftOccurrenceId=?1 and status<>'REMOVED'",added.id));
            AssignmentPlanEntity plan=f.plans.stream().filter(p->!added.localDate.isBefore(p.weekStart)
                && added.localDate.isBefore(p.weekStart.plusDays(7))).findFirst().orElseThrow();
            @SuppressWarnings("unchecked") List<ShiftOccurrenceEntity> visible=(List<ShiftOccurrenceEntity>)
                method.invoke(io.quarkus.arc.ClientProxy.unwrap(assignments),plan);
            assertTrue(visible.stream().anyMatch(s->s.id.equals(added.id)));
            UUID retiredId=removed.get(week).id;
            assertTrue(visible.stream().noneMatch(s->s.id.equals(retiredId)));
            assertEquals("PUBLISHED",plan.status);
        }
    }

    @Test @TestTransaction
    void formatChangeReleasesFutureDraftAndPublishedAssignments() {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        ShiftOccurrenceEntity current=occurrence(f,today,"DAY");
        ShiftOccurrenceEntity future=occurrence(f,today.plusDays(1),"DAY");
        assignment(future).status="DRAFT";
        catalog.apply(update(f,"12/6",new RotationInput("6-1",7),day("07:00","19:00",127),night()),"rotation");
        em.flush();
        assertTrue(current.required); assertEquals("PUBLISHED",assignment(current).status);
        assertFalse(future.required); assertEquals("REMOVED",assignment(future).status);
        assertNotEquals(future.id,active(f,future.localDate,"DAY").id);
    }

    @Test @TestTransaction
    void templatesAndHistoricalRowsKeepOriginalHoursAndPublishedReadsDoNotInventPastShifts() throws Exception {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        ShiftOccurrenceEntity past=occurrence(f,today.minusDays(1),"DAY");
        ShiftOccurrenceEntity current=occurrence(f,today,"DAY");
        ShiftOccurrenceEntity future=occurrence(f,today.plusDays(1),"DAY");
        UUID originalTemplate=future.templateId;
        String snapshot=f.plans.getFirst().publishedSnapshotJson;
        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),day("09:00","19:00",127),night()),"new-hours");
        em.flush();
        PostShiftTemplate old=PostShiftTemplate.findById(originalTemplate);
        assertFalse(old.active); assertEquals(LocalTime.of(7,0),old.startTime);
        ShiftOccurrenceEntity next=active(f,future.localDate,"DAY");
        assertNotEquals(originalTemplate,next.templateId);
        assertEquals(LocalTime.of(7,0),past.startsAt.atZone(ZONE).toLocalTime());
        assertEquals(LocalTime.of(7,0),current.startsAt.atZone(ZONE).toLocalTime());
        long count=ShiftOccurrenceEntity.count("postId=?1 and startsAt<?2",f.post.id,today.plusDays(1).atStartOfDay(ZONE).toInstant());
        materialize(f,f.plans.getFirst().weekStart);
        assertEquals(count,ShiftOccurrenceEntity.count("postId=?1 and startsAt<?2",f.post.id,today.plusDays(1).atStartOfDay(ZONE).toInstant()));
        var history=AssignmentResource.class.getDeclaredMethod("historicalShifts",Set.class,Instant.class,Instant.class);
        history.setAccessible(true);
        @SuppressWarnings("unchecked") List<AssignmentResource.ShiftDto> rows=(List<AssignmentResource.ShiftDto>)history.invoke(
            io.quarkus.arc.ClientProxy.unwrap(assignments),Set.of(f.post.id),today.atStartOfDay(ZONE).toInstant(),today.plusDays(7).atStartOfDay(ZONE).toInstant());
        var historical=rows.stream().filter(s->s.id().equals(future.id)).findFirst().orElseThrow();
        assertEquals(future.startsAt,historical.startsAt());
        assertEquals(originalTemplate,historical.templateId());
        assertEquals("REMOVED",assignment(future).status);
        assertEquals(snapshot,f.plans.getFirst().publishedSnapshotJson);
        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),day("10:00","20:00",127),night()),"another-change");
        em.flush();
        assertEquals(LocalTime.of(7,0),old.startTime);
        assertEquals(LocalTime.of(9,0),next.startsAt.atZone(ZONE).toLocalTime());
        assertFalse(next.required);
        assertEquals(LocalTime.of(10,0),active(f,future.localDate,"DAY").startsAt.atZone(ZONE).toLocalTime());
        // A new draft queried for a previous week must not fabricate history from today's contract.
        AssignmentPlanEntity historicalPlan=new AssignmentPlanEntity();historicalPlan.instanceCountryId=tenant.instanceCountryId();
        historicalPlan.companyId=f.company.id;historicalPlan.weekStart=f.plans.getFirst().weekStart.minusWeeks(1);
        historicalPlan.status="DRAFT";historicalPlan.persist();em.flush();
        long before=ShiftOccurrenceEntity.count("postId=?1 and localDate>=?2 and localDate<?3",f.post.id,historicalPlan.weekStart,historicalPlan.weekStart.plusWeeks(1));
        materialize(f,historicalPlan.weekStart);
        assertEquals(before,ShiftOccurrenceEntity.count("postId=?1 and localDate>=?2 and localDate<?3",f.post.id,historicalPlan.weekStart,historicalPlan.weekStart.plusWeeks(1)));
    }

    @Test @TestTransaction
    void existingPostUpsertCannotReplaceHistoricalHoursEvenWhenLabeledCreated() {
        Fixture f=fixture();LocalDate today=LocalDate.now(ZONE);
        ShiftOccurrenceEntity current=occurrence(f,today,"DAY");
        ShiftOccurrenceEntity future=occurrence(f,today.plusDays(1),"DAY");
        CatalogEventRequest update=update(f,"12/7",new RotationInput("7-0",7),day("08:00","18:00",127),night());
        CatalogEventRequest upsert=new CatalogEventRequest(update.eventId(),CREATED,update.instanceCountryId(),update.commercialVersion(),
            update.occurredAt(),update.client(),update.service(),update.points(),update.services());
        catalog.apply(upsert,"existing-upsert");em.flush();
        assertTrue(current.required);assertEquals("PUBLISHED",assignment(current).status);
        assertEquals(LocalTime.of(7,0),current.startsAt.atZone(ZONE).toLocalTime());
        assertFalse(future.required);assertEquals("REMOVED",assignment(future).status);
        assertNotEquals(future.templateId,active(f,future.localDate,"DAY").templateId);
    }

    @Test @TestTransaction
    void newPostCreatesCellsTodayInPublishedWeeksForCreatedAndUpdatedEvents() {
        for (String eventType : List.of(CREATED, UPDATED)) {
            Fixture f = fixture();
            LocalDate today = LocalDate.now(ZONE);
            ShiftOccurrenceEntity existing = occurrence(f, today, "DAY");
            String publication = f.plans.getFirst().publishedSnapshotJson;
            CatalogEventRequest event = newPostEvent(f, eventType);
            CatalogResponse response = catalog.apply(event, "new-post"); em.flush();
            UUID postId = response.points().getFirst().posts().getFirst().sgiId();
            assertEquals(2, ShiftOccurrenceEntity.count("postId=?1 and localDate=?2 and required=true", postId, today));
            assertEquals(0, ShiftOccurrenceEntity.count("postId=?1 and localDate<?2", postId, today));
            ShiftOccurrenceEntity overnight = ShiftOccurrenceEntity.find("postId=?1 and localDate=?2 and shiftCode='NIGHT'", postId, today).firstResult();
            assertEquals(today.plusDays(1), overnight.endsAt.atZone(ZONE).toLocalDate());
            assertTrue(existing.required); assertEquals("PUBLISHED", assignment(existing).status);
            assertEquals(publication, f.plans.getFirst().publishedSnapshotJson);
            assertEquals("PUBLISHED", f.plans.getFirst().status);
            assertEquals(14, f.plans.getFirst().publishedAssignedShifts);
            for (AssignmentPlanEntity plan : f.plans) {
                LocalDate date = plan.weekStart.isBefore(today) ? today : plan.weekStart;
                assertEquals(2, ShiftOccurrenceEntity.count("postId=?1 and localDate=?2 and required=true", postId, date));
            }
            long count = ShiftOccurrenceEntity.count("postId=?1", postId);
            catalog.apply(event, "retry");
            newPostShifts.ensureForPost(PostEntity.findById(postId)); em.flush();
            assertEquals(count, ShiftOccurrenceEntity.count("postId=?1", postId));
            assertEquals(0, OperationalAssignmentEntity.count("shiftOccurrenceId in (select s.id from ShiftOccurrenceEntity s where s.postId=?1)", postId));
        }
    }

    @Test @TestTransaction
    void companyAssignedAfterArrivalCreatesTodayCellsAndSkipsClosedPlans() {
        Fixture f = fixture(); LocalDate today = LocalDate.now(ZONE);
        f.point.companyId = null;
        CatalogResponse response = catalog.apply(newPostEvent(f, UPDATED), "no-company"); em.flush();
        UUID postId = response.points().getFirst().posts().getFirst().sgiId();
        assertEquals(0, ShiftOccurrenceEntity.count("postId=?1", postId));
        f.plans.get(1).status = "CLOSED";
        f.point.companyId = f.company.id;
        newPostShifts.ensureForPoint(f.point); em.flush();
        assertEquals(2, ShiftOccurrenceEntity.count("postId=?1 and localDate=?2", postId, today));
        assertEquals(0, ShiftOccurrenceEntity.count("postId=?1 and localDate>=?2 and localDate<?3", postId,
                f.plans.get(1).weekStart, f.plans.get(1).weekStart.plusDays(7)));
        long count = ShiftOccurrenceEntity.count("postId=?1", postId);
        newPostShifts.ensureForPoint(f.point); em.flush();
        assertEquals(count, ShiftOccurrenceEntity.count("postId=?1", postId));
    }

    @Test @TestTransaction
    void newPostRespectsOperatingDaysAndInactiveCommercialStatus() {
        Fixture f = fixture(); LocalDate today = LocalDate.now(ZONE);
        int tomorrowOnly = 1 << (today.plusDays(1).getDayOfWeek().getValue()-1);
        PostInput input = new PostInput(null,null,"Calendario","12/7",BigDecimal.ONE,"I","ACTIVE",null,null,null,null,
                new RotationInput("7-0",7), List.of(day("07:00","19:00",tomorrowOnly)));
        CatalogEventRequest base = newPostEvent(f, CREATED);
        CatalogResponse response = catalog.apply(new CatalogEventRequest(base.eventId(),base.eventType(),base.instanceCountryId(),
                base.commercialVersion(),base.occurredAt(),base.client(),base.service(),
                List.of(new PointInput(f.pointCode,f.point.name,"Guayas","Guayaquil","ACTIVE",null,List.of(input))),null), "calendar");
        UUID postId = response.points().getFirst().posts().getFirst().sgiId(); em.flush();
        assertEquals(0, ShiftOccurrenceEntity.count("postId=?1 and localDate=?2",postId,today));
        // Sunday may put tomorrow outside the current week, but the next published week exists.
        assertEquals(1, ShiftOccurrenceEntity.count("postId=?1 and localDate=?2",postId,today.plusDays(1)));
        PostEntity post = PostEntity.findById(postId); post.commercialStatus = "INACTIVE";
        long count = ShiftOccurrenceEntity.count("postId=?1",postId);
        newPostShifts.ensureForPost(post); em.flush();
        assertEquals(count, ShiftOccurrenceEntity.count("postId=?1",postId));
    }

    @Test @TestTransaction
    void scheduleRevisionOnlyRecalculatesResponsiblesOfTheModifiedPoint() {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        occurrence(f,today.plusDays(1),"DAY");
        // Otro Punto de la misma compañía con turnos en las mismas semanas publicadas.
        PostInput input=new PostInput(null,null,"Acceso","12/7",BigDecimal.ONE,"I","ACTIVE",null,null,null,null,
            new RotationInput("7-0",7),List.of(day("07:00","19:00",127)));
        CatalogResponse created=catalog.apply(new CatalogEventRequest(UUID.randomUUID().toString(),CREATED,
            tenant.instanceCountryId(),"v1",Instant.now(),f.client,f.service,
            List.of(new PointInput(f.pointCode+"-B","Otro punto","Guayas","Guayaquil","ACTIVE",null,List.of(input))),null),"other-point");
        PointEntity other=PointEntity.findById(created.points().getFirst().sgiId());
        other.companyId=f.company.id; newPostShifts.ensureForPoint(other); em.flush();

        catalog.apply(update(f,"12/7",new RotationInput("7-0",7),day("08:00","20:00",127),night()),"one-point");
        em.flush();

        assertTrue(PointResponsibilityEntity.count("pointId=?1",f.point.id)>0);
        assertEquals(0,PointResponsibilityEntity.count("pointId=?1",other.id));
    }

    /** Un puesto INACTIVE libera sus turnos futuros publicados; sin esto la Consola seguía exigiendo relevos y consignas. */
    @Test @TestTransaction
    void inactivatedPostReleasesFutureShiftsAndKeepsTodayAndHistory() {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        ShiftOccurrenceEntity current=occurrence(f,today,"DAY");
        ShiftOccurrenceEntity tomorrow=occurrence(f,today.plusDays(1),"DAY");
        ShiftOccurrenceEntity nextWeek=occurrence(f,today.plusDays(8),"NIGHT");
        String snapshot=f.plans.getFirst().publishedSnapshotJson;
        PostInput inactive=new PostInput(f.post.code,null,null,null,null,null,"INACTIVE",null,null,null,null,null,null);
        catalog.apply(new CatalogEventRequest(UUID.randomUUID().toString(),INACTIVATED,tenant.instanceCountryId(),"baja-v1",
            Instant.now(),f.client,f.service,
            List.of(new PointInput(f.pointCode,f.point.name,"Guayas","Guayaquil","ACTIVE",null,List.of(inactive))),null),"baja");
        em.flush();
        assertEquals("INACTIVE",f.post.commercialStatus);
        assertTrue(current.required); assertEquals("PUBLISHED",assignment(current).status);
        assertFalse(tomorrow.required); assertEquals("REMOVED",assignment(tomorrow).status);
        assertTrue(assignment(tomorrow).reassignmentReason.startsWith("Inactivación comercial"));
        assertFalse(nextWeek.required); assertEquals("REMOVED",assignment(nextWeek).status);
        assertEquals(0,PostShiftTemplate.count("postId=?1 and active=true",f.post.id));
        // No nacen celdas de reemplazo y la publicación original no se reescribe.
        assertNull(active(f,tomorrow.localDate,"DAY"));
        assertEquals(snapshot,f.plans.getFirst().publishedSnapshotJson);
        assertEquals("PUBLISHED",f.plans.getFirst().status);
    }

    /** La inactivación cascada: un punto INACTIVE (igual que servicio o cliente) libera los turnos de sus puestos ACTIVE. */
    @Test @TestTransaction
    void inactivatedPointReleasesFutureShiftsOfItsActivePosts() {
        Fixture f=fixture(); LocalDate today=LocalDate.now(ZONE);
        ShiftOccurrenceEntity current=occurrence(f,today,"DAY");
        ShiftOccurrenceEntity future=occurrence(f,today.plusDays(2),"DAY");
        PostInput post=new PostInput(f.post.code,null,"Acceso","12/7",BigDecimal.ONE,"I","ACTIVE",null,null,null,null,
            new RotationInput("7-0",7),List.of(day("07:00","19:00",127),night()));
        catalog.apply(new CatalogEventRequest(UUID.randomUUID().toString(),INACTIVATED,tenant.instanceCountryId(),"baja-punto-v1",
            Instant.now(),f.client,f.service,
            List.of(new PointInput(f.pointCode,f.point.name,"Guayas","Guayaquil","INACTIVE",null,List.of(post))),null),"baja-punto");
        em.flush();
        assertEquals("INACTIVE",f.point.status);
        assertTrue(current.required); assertEquals("PUBLISHED",assignment(current).status);
        assertFalse(future.required); assertEquals("REMOVED",assignment(future).status);
        assertEquals(0,PostShiftTemplate.count("postId=?1 and active=true",f.post.id));
        assertNull(active(f,future.localDate,"DAY"));
    }

    private CatalogEventRequest newPostEvent(Fixture f, String type) {
        PostInput input = new PostInput(null,null,"Puesto nuevo","12/7",BigDecimal.ONE,"I","ACTIVE",null,null,null,null,
                new RotationInput("7-0",7),List.of(day("07:00","19:00",127),night()));
        return new CatalogEventRequest(UUID.randomUUID().toString(),type,tenant.instanceCountryId(),"new-post-v1",Instant.now(),
                f.client,f.service,List.of(new PointInput(f.pointCode,f.point.name,"Guayas","Guayaquil","ACTIVE",null,List.of(input))),null);
    }

    @Test @TestTransaction
    void resolvesCoreCompanyIdWithoutChangingPointOperationalAssignment() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID coreCompanyId = UUID.randomUUID();
        Company company = new Company();
        company.instanceCountryId = tenant.instanceCountryId();
        company.coreCatalogId = coreCompanyId;
        company.code = "CO-" + suffix;
        company.name = "Compañía " + suffix;
        company.status = "ACTIVE";
        company.sourceSystem = "CORE";
        company.companyType = "SECURITY";
        company.versionNumber = 1;
        company.persist();

        ClientInput client = new ClientInput("CLI-" + suffix, "Cliente " + suffix, null, "ACTIVE");
        ServiceInput service = new ServiceInput("SER-" + suffix, "Servicio", client.code(), "ACTIVE", null);
        PostInput post = new PostInput(null, null, "Acceso", "12/7", BigDecimal.ONE, "I", "ACTIVE",
                null, null, null, null, new RotationInput("7-0", 7), List.of(day("07:00", "19:00", 127)));
        CatalogEventRequest request = new CatalogEventRequest(UUID.randomUUID().toString(), CREATED,
                tenant.instanceCountryId(), "v1", Instant.now(), client, service,
                List.of(new PointInput("PTO-" + suffix, "Punto", "Guayas", "Guayaquil", "ACTIVE",
                        coreCompanyId, List.of(post))), null);

        CatalogResponse response = catalog.apply(request, "company-resolution");
        AppliedPoint appliedPoint = response.points().getFirst();
        assertEquals(coreCompanyId, appliedPoint.company().coreCatalogId());
        assertEquals(company.id, appliedPoint.company().sgiId());
        PointEntity persistedPoint = PointEntity.findById(appliedPoint.sgiId());
        assertNull(persistedPoint.companyId);

        CatalogResponse replay = catalog.apply(request, "company-resolution-retry");
        assertEquals(appliedPoint.company(), replay.points().getFirst().company());
    }

    private record Fixture(PostEntity post, PointEntity point, Company company, UUID employee,
        List<AssignmentPlanEntity> plans, ClientInput client, ServiceInput service, String pointCode) {}

    private Fixture fixture() {
        String suffix=UUID.randomUUID().toString().substring(0,8);
        ClientInput client=new ClientInput("CLI-"+suffix,"Cliente "+suffix,null,"ACTIVE");
        ServiceInput service=new ServiceInput("SER-"+suffix,"Servicio",client.code(),"ACTIVE",null);
        String pointCode="PTO-"+suffix;
        PostInput post=new PostInput(null,null,"Acceso","12/7",BigDecimal.ONE,"I","ACTIVE",null,null,null,null,
            new RotationInput("7-0",7),List.of(day("07:00","19:00",127),night()));
        CatalogResponse created=catalog.apply(new CatalogEventRequest(UUID.randomUUID().toString(),CREATED,
            tenant.instanceCountryId(),"v1",Instant.now(),client,service,
            List.of(new PointInput(pointCode,"Punto "+suffix,"Guayas","Guayaquil","ACTIVE",null,List.of(post))),null),"fixture");
        PostEntity entity=PostEntity.findById(created.points().getFirst().posts().getFirst().sgiId());
        PointEntity point=PointEntity.findById(entity.pointId);
        Company company=new Company(); company.instanceCountryId=tenant.instanceCountryId(); company.code="CO-"+suffix;
        company.name="Company "+suffix; company.status="ACTIVE"; company.sourceSystem="TEST";
        company.companyType="SECURITY"; company.versionNumber=1; company.persist(); point.companyId=company.id;
        UUID employee=UUID.randomUUID();
        EmployeeOperationalSnapshot person=new EmployeeOperationalSnapshot(); person.instanceCountryId=tenant.instanceCountryId();
        person.employeeId=employee; person.companyId=company.id; person.fullName="Agente prueba";
        person.roleCode="AGENTE_SEGURIDAD"; person.employmentStatus="ACTIVE"; person.updatedFromSourceAt=Instant.now(); person.persist();
        List<AssignmentPlanEntity> plans=new ArrayList<>();
        LocalDate week=LocalDate.now(ZONE).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        for(int n=0;n<4;n++) {
            AssignmentPlanEntity plan=new AssignmentPlanEntity(); plan.instanceCountryId=tenant.instanceCountryId();
            plan.companyId=company.id; plan.weekStart=week.plusWeeks(n); plan.status="PUBLISHED";
            plan.publishedAt=Instant.now(); plan.publishedByUsername="coordinator";
            plan.publishedSnapshotJson="{\"originalPublication\":\""+suffix+n+"\"}";
            plan.publishedRequiredShifts=14; plan.publishedAssignedShifts=14; plan.publishedCoveragePct=BigDecimal.valueOf(100);
            plan.persist(); plans.add(plan);
        }
        em.flush(); return new Fixture(entity,point,company,employee,plans,client,service,pointCode);
    }

    private ShiftOccurrenceEntity occurrence(Fixture f, LocalDate date, String code) {
        PostShiftTemplate t=PostShiftTemplate.find("postId=?1 and shiftCode=?2",f.post.id,code).firstResult();
        ShiftOccurrenceEntity s=new ShiftOccurrenceEntity(); s.instanceCountryId=tenant.instanceCountryId(); s.postId=f.post.id;
        s.templateId=t.id; s.localDate=date; s.shiftCode=code; s.shiftName=t.shiftName; s.commercialVersion="v1"; s.required=true;
        s.startsAt=date.atTime(t.startTime).atZone(ZONE).toInstant();
        s.endsAt=(t.endTime.isAfter(t.startTime)?date:date.plusDays(1)).atTime(t.endTime).atZone(ZONE).toInstant();
        s.persist(); assign(f,s); em.flush(); return s;
    }
    private OperationalAssignmentEntity assign(Fixture f, ShiftOccurrenceEntity shift) {
        AssignmentPlanEntity plan=f.plans.stream().filter(p->!shift.localDate.isBefore(p.weekStart)
            && shift.localDate.isBefore(p.weekStart.plusDays(7))).findFirst().orElse(f.plans.getFirst());
        OperationalAssignmentEntity a=new OperationalAssignmentEntity(); a.instanceCountryId=tenant.instanceCountryId();
        a.assignmentPlanId=plan.id; a.shiftOccurrenceId=shift.id; a.employeeId=f.employee;
        a.status="PUBLISHED"; a.assignedByUsername="coordinator"; a.assignedAt=Instant.now(); a.persist(); return a;
    }
    private OperationalAssignmentEntity assignment(ShiftOccurrenceEntity s) {
        return OperationalAssignmentEntity.find("shiftOccurrenceId=?1",s.id).firstResult();
    }
    private ShiftOccurrenceEntity active(Fixture f, LocalDate date, String code) {
        return ShiftOccurrenceEntity.find("postId=?1 and localDate=?2 and shiftCode=?3 and required=true",f.post.id,date,code).firstResult();
    }
    private CatalogEventRequest update(Fixture f,String format,RotationInput rotation,ShiftInput... shifts) {
        PostInput post=new PostInput(f.post.code,null,"Acceso actualizado",format,BigDecimal.ONE,"I","ACTIVE",null,null,null,null,rotation,List.of(shifts));
        return new CatalogEventRequest(UUID.randomUUID().toString(),UPDATED,tenant.instanceCountryId(),UUID.randomUUID().toString(),
            Instant.now(),f.client,f.service,List.of(new PointInput(f.pointCode,f.point.name,"Guayas","Guayaquil","ACTIVE",null,List.of(post))),null);
    }
    private static ShiftInput day(String start,String end,int mask) {
        return new ShiftInput("DAY","Diurno",LocalTime.parse(start),LocalTime.parse(end),mask,true);
    }
    private static ShiftInput night() {return new ShiftInput("NIGHT","Nocturno",LocalTime.of(19,0),LocalTime.of(7,0),127,true);}
    private void materialize(Fixture f,LocalDate week) throws Exception {
        var method=AssignmentResource.class.getDeclaredMethod("materializeShifts",UUID.class,LocalDate.class);
        method.setAccessible(true); method.invoke(io.quarkus.arc.ClientProxy.unwrap(assignments),f.company.id,week); em.flush();
    }
}
