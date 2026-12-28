package com.cajamarca.sgi.comando.draw;

import static org.junit.jupiter.api.Assertions.*;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.draw.PositionDrawGroupService.GroupDto;
import com.cajamarca.sgi.comando.draw.PositionDrawService.Outcome;
import com.cajamarca.sgi.comando.operations.*;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.WebApplicationException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Sorteo por grupo de puestos: reserva, vigencia de los cambios y ejecución entre puntos. En cada prueba la llamada que falla va al final. */
@QuarkusTest
class PositionDrawGroupTest {
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    private static final LocalDate DAY = LocalDate.of(2098, 1, 8);              // miércoles
    private static final String WHY = "Prueba de sorteo por grupo";

    @Inject PositionDrawGroupService groups;
    @Inject PositionDrawService draws;
    @Inject AssignmentPublicationService publications;
    @Inject TenantContext tenant;
    @Inject EntityManager em;

    // ---------------------------------------------------------------- configuración

    @Test @TestTransaction
    void aGroupIsSharedByItsPointsStartsInactiveAndIsHiddenElsewhere() {
        PointEntity a = point(), b = sibling(a, "Patio 2"), c = sibling(a, "Patio 3");
        PostEntity a1 = post(a), a2 = post(a), b1 = post(b); post(c);
        GroupDto g = groups.create(a, "  Sorteo   operativo ", List.of(a1.id, b1.id), "coord");
        assertEquals("Sorteo operativo", g.name());
        assertFalse(g.enabled());
        assertEquals(2, g.pointCount());
        assertEquals(List.of(g.id()), groups.forPoint(a).stream().map(GroupDto::id).toList());
        assertEquals(List.of(g.id()), groups.forPoint(b).stream().map(GroupDto::id).toList());
        assertTrue(groups.forPoint(c).isEmpty());
        var eligible = groups.eligiblePosts(a).stream().flatMap(p -> p.posts().stream()).collect(Collectors.toMap(p -> p.postId(), p -> p));
        assertEquals(4, eligible.size());
        assertEquals(g.id(), eligible.get(a1.id).groupId(), "un grupo inactivo también reserva");
        assertNull(eligible.get(a2.id).groupId(), "elegir un punto no incorpora sus demás puestos");
        assertEquals("CREATED", groups.history(g.id()).getFirst().action());
    }

    @Test @TestTransaction
    void aClientWithoutGroupsListsItsPostsAsFree() {
        PointEntity a = point(), b = sibling(a, "Patio 2");
        post(a); post(b);
        var posts = groups.eligiblePosts(a).stream().flatMap(p -> p.posts().stream()).toList();
        assertEquals(2, posts.size());
        assertTrue(posts.stream().allMatch(p -> p.groupId() == null && p.active()));
        assertTrue(groups.forPoint(a).isEmpty());
    }

    @Test @TestTransaction
    void aPostOfAnInactiveGroupCannotJoinAnother() {
        PointEntity a = point();
        PostEntity p1 = post(a), p2 = post(a), p3 = post(a);
        groups.create(a, "Uno", List.of(p1.id, p2.id), "coord");
        assertConflict(() -> groups.create(a, "Dos", List.of(p2.id, p3.id), "coord"));
    }

    @Test @TestTransaction
    void disablingKeepsThePostsAndOnlyRemovingThemFreesThem() {
        PointEntity a = point();
        PostEntity p1 = post(a), p2 = post(a), p3 = post(a), p4 = post(a);
        GroupDto g = enabled(groups.create(a, "Uno", List.of(p1.id, p2.id, p3.id), "coord"));
        g = groups.setEnabled(g.id(), g.version(), false, WHY, "coord", a.id);
        assertEquals(3, g.postCount());
        g = groups.update(g.id(), g.version(), "Uno", List.of(p1.id, p2.id), "coord", a.id);
        assertEquals(2, groups.create(a, "Dos", List.of(p3.id, p4.id), "coord").postCount());
        assertEquals(1, groups.history(g.id()).stream().filter(h -> h.removedPosts().size() == 1).count());
    }

    @Test @TestTransaction
    void anOutdatedVersionDoesNotOverwrite() {
        PointEntity a = point();
        PostEntity p1 = post(a), p2 = post(a);
        GroupDto g = groups.create(a, "Uno", List.of(p1.id, p2.id), "coord");
        GroupDto renamed = groups.update(g.id(), g.version(), "Otro nombre", List.of(p1.id, p2.id), "coord", a.id);
        assertEquals(g.id(), renamed.id());
        assertEquals(g.version() + 1, renamed.version());
        assertConflict(() -> groups.update(g.id(), g.version(), "Pisado", List.of(p1.id, p2.id), "coord", a.id));
    }

    @Test @TestTransaction
    void postsOfAnotherClientAreRejected() {
        PointEntity a = point(), other = point();
        PostEntity p1 = post(a), foreign = post(other);
        assertThrows(IllegalArgumentException.class, () -> groups.create(a, "Cruce", List.of(p1.id, foreign.id), "coord"));
    }

    @Test @TestTransaction
    void postsOfAnotherCompanyOfTheSameClientAreRejected() {
        PointEntity a = point(), b = sibling(a, "Patio 2");
        b.companyId = point().companyId;
        PostEntity p1 = post(a), p2 = post(b);
        em.flush();
        assertThrows(IllegalArgumentException.class, () -> groups.create(a, "Cruce", List.of(p1.id, p2.id), "coord"));
    }

    @Test @TestTransaction
    void anActiveGroupCannotDropBelowTwoPosts() {
        PointEntity a = point();
        PostEntity p1 = post(a), p2 = post(a);
        GroupDto g = enabled(groups.create(a, "Uno", List.of(p1.id, p2.id), "coord"));
        assertThrows(IllegalArgumentException.class, () -> groups.update(g.id(), g.version(), "Uno", List.of(p1.id), "coord", a.id));
    }

    @Test @TestTransaction
    void aGroupWithoutPostsKeepsItsHistoryAndResultsAndNeedsTwoPostsToBeEnabledAgain() {
        Scenario s = scenario(3);
        s.day(DAY, 7);
        List<UUID> ids = s.postIds();
        GroupDto g = enabled(groups.create(s.a, "Operativo", ids, "coord"));
        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));
        Map<UUID, UUID> assigned = s.effective();
        g = groups.setEnabled(g.id(), g.version(), false, WHY, "coord", s.a.id);
        assertEquals(3, g.postCount(), "desactivar no libera puestos");
        assertTrue(groups.withoutPosts(s.a).isEmpty());
        g = groups.update(g.id(), g.version(), "Operativo", List.of(), "coord", s.a.id);

        assertTrue(groups.forPoint(s.a).isEmpty());
        assertEquals(List.of(g.id()), groups.withoutPosts(s.a).stream().map(GroupDto::id).toList());
        assertEquals(List.of(g.id()), groups.withoutPosts(s.b).stream().map(GroupDto::id).toList());
        assertTrue(groups.withoutPosts(point()).isEmpty(), "otro cliente no lo ve");
        assertEquals(4, groups.history(g.id()).size());
        assertEquals(assigned, s.effective(), "las asignaciones ya sorteadas no cambian");
        assertEquals(1, DrawEntities.Draw.count("instanceCountryId=?1 and drawGroupId=?2 and status='APPLIED'", tenant.instanceCountryId(), g.id()));

        g = groups.update(g.id(), g.version(), "Operativo", ids.subList(0, 2), "coord", s.a.id);
        g = enabled(g);
        assertTrue(g.enabled(), "con dos puestos se reactiva");
        g = groups.setEnabled(g.id(), g.version(), false, WHY, "coord", s.a.id);
        GroupDto one = groups.update(g.id(), g.version(), "Operativo", ids.subList(0, 1), "coord", s.a.id);
        assertThrows(IllegalArgumentException.class, () -> enabled(one));
    }

    // ---------------------------------------------------------------- compatibilidad de turnos

    @Test @TestTransaction
    void withoutCompatiblePostsItIsSavedInactiveButCannotBeEnabled() {
        PointEntity a = point(), b = sibling(a, "Patio 2");
        PostEntity p1 = post(a), p2 = post(b);
        only(p1, "D12", "Diurno", 127); only(p2, "D08", "Diurno", 127);          // mismo nombre, otro código: no son compatibles
        GroupDto g = groups.create(a, "Distintos", List.of(p1.id, p2.id), "coord");
        assertFalse(g.enabled());
        assertFalse(g.compatible());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> enabled(g));
        assertTrue(e.getMessage().contains("ningún puesto comparte turno") && e.getMessage().contains("D12") && e.getMessage().contains("D08"), e.getMessage());
    }

    @Test @TestTransaction
    void theSameShiftOnDifferentDaysIsNotCompatible() {
        PointEntity a = point();
        PostEntity p1 = post(a), p2 = post(a);
        only(p1, "D12", "Diurno", 0b0011111); only(p2, "D12", "Diurno", 0b1100000);
        assertFalse(groups.create(a, "Días distintos", List.of(p1.id, p2.id), "coord").compatible());
    }

    @Test @TestTransaction
    void partialCompatibilityCanBeEnabledAndNamesThePostsLeftOut() {
        PointEntity a = point();
        PostEntity p1 = post(a), p2 = post(a), p3 = post(a);
        only(p1, "D12", "Diurno", 127); only(p2, "D12", "Diurno", 127); only(p3, "D08", "Diurno", 127);
        GroupDto g = enabled(groups.create(a, "Parcial", List.of(p1.id, p2.id, p3.id), "coord"));
        assertTrue(g.enabled() && g.compatible());
        assertEquals(List.of(p3.id), g.points().getFirst().posts().stream().filter(p -> !p.compatible()).map(p -> p.postId()).toList());
        assertThrows(IllegalArgumentException.class, () -> groups.update(g.id(), g.version(), "Parcial", List.of(p1.id, p3.id), "coord", a.id));
    }

    @Test @TestTransaction
    void onlyCompatibleSubgroupsAreDrawnAndTheRestIsRecordedWithItsReason() {
        Scenario s = scenario(6);
        s.dayAt(DAY, Map.of(0, 7, 1, 7, 2, 19, 3, 7));                          // el 2 es el único nocturno; 4 y 5 no tienen turno ese día
        List<UUID> ids = s.postIds();
        ShiftOccurrenceEntity empty = s.shifts().stream().filter(x -> x.postId.equals(ids.get(3))).findFirst().orElseThrow();
        OperationalAssignmentEntity.<OperationalAssignmentEntity>list("instanceCountryId=?1 and shiftOccurrenceId=?2", tenant.instanceCountryId(), empty.id)
            .getFirst().status = "REMOVED";
        s.posts.get(5).commercialStatus = "INACTIVE"; em.flush();
        List<String> planBefore = s.plannedRows();
        GroupDto g = groups.create(s.a, "Operativo", ids.subList(0, 5), "coord");
        DrawEntities.GroupPost inactive = new DrawEntities.GroupPost();
        inactive.instanceCountryId = tenant.instanceCountryId(); inactive.groupId = g.id(); inactive.postId = ids.get(5); inactive.persist(); em.flush();
        g = enabled(g);
        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));
        assertEquals(Map.of(ids.get(2), "SIN_PUESTO_COMPATIBLE", ids.get(3), "SIN_AGENTE", ids.get(4), "SIN_TURNO", ids.get(5), "PUESTO_NO_VIGENTE"), omitted(g));
        assertEquals(planBefore, s.plannedRows(), "turnos, horarios y agente planificado iguales");
        assertEquals(DAY, draws.runs(g.id()).getFirst().day());
    }

    @Test @TestTransaction
    void aDayWithoutExchangeAlsoRecordsWhy() {
        Scenario s = scenario(2);
        s.day(DAY, 7);
        absent(s.effective().get(s.postIds().get(0)), at(DAY, 7), at(DAY, 19));
        GroupDto g = enabled(groups.create(s.a, "Operativo", s.postIds(), "coord"));
        assertEquals(Outcome.SKIPPED, draws.execute(g.id(), "D:" + DAY, at(DAY, 7).minusSeconds(1800)));
        assertEquals("SIN_DISTRIBUCION_VALIDA", result(g).reason);
        assertEquals(Set.of("SIN_REPARTO_VALIDO"), new HashSet<>(omitted(g).values()));
    }

    /** Con la hora real: las demás pruebas usan fechas lejanas y no ven el margen de Asignaciones, que se compara con el reloj del sistema. */
    @Test @TestTransaction
    void theDrawRunsInsideTheLastHourWhenManualChangesAreAlreadyClosed() {
        Scenario s = scenario(3);
        s.day(DAY, 7);
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS), start = now.plusSeconds(59 * 60 + 31);      // como en producción: 06:00:29 para el turno de las 07:00
        s.shifts().forEach(x -> { x.startsAt = start; x.endsAt = start.plusSeconds(43200); });
        em.flush();
        Map<UUID, UUID> before = s.effective();
        List<String> planBefore = s.plannedRows();
        GroupDto g = enabled(groups.create(s.a, "Operativo", s.postIds(), "coord"));
        assertFalse(publications.editable(start), "el coordinador ya no puede cambiar ese turno");
        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY, now));
        Map<UUID, UUID> after = s.effective();
        before.forEach((post, person) -> assertNotEquals(person, after.get(post), "todo agente cambia de puesto"));
        assertEquals(new HashSet<>(before.values()), new HashSet<>(after.values()));
        assertEquals(planBefore, s.plannedRows(), "turnos, horarios y agente planificado iguales");
        assertTrue(omitted(g).isEmpty());
    }

    // ---------------------------------------------------------------- vigencia de un cambio

    @Test @TestTransaction
    void anUpdateAppliesToTheNextShiftAndNeverToTheOneInProgress() {
        Scenario s = scenario(2);
        s.day(DAY, 7); s.day(DAY.plusDays(1), 7);
        GroupDto g = enabled(groups.create(s.a, "Operativo", s.postIds(), "coord"));
        changedAt(g, at(DAY, 7).plusSeconds(3 * 3600));                          // se guarda con el turno de las 07:00 en curso
        assertTrue(draws.dueGroups(at(DAY, 6)).stream().noneMatch(d -> d.groupId().equals(g.id())));
        assertEquals(Outcome.NOTHING, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));
        assertEquals(at(DAY.plusDays(1), 7), draws.nextDrawShift(groups.require(g.id()), at(DAY, 10)));
        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY.plusDays(1), at(DAY.plusDays(1), 6)));
    }

    @Test @TestTransaction
    void changingPostsMovesTheEffectiveMomentButRenamingDoesNot() {
        PointEntity a = point();
        PostEntity p1 = post(a), p2 = post(a), p3 = post(a);
        GroupDto g = enabled(groups.create(a, "Uno", List.of(p1.id, p2.id), "coord"));
        Instant old = Instant.parse("2020-01-01T00:00:00Z");
        changedAt(g, old);
        g = groups.update(g.id(), g.version(), "Dos", List.of(p1.id, p2.id), "coord", a.id);
        assertEquals(old, groups.require(g.id()).effectiveAfter);
        g = groups.update(g.id(), g.version(), "Dos", List.of(p1.id, p2.id, p3.id), "coord", a.id);
        assertTrue(groups.require(g.id()).effectiveAfter.isAfter(old));
    }

    @Test @TestTransaction
    void editingAfterTheDrawOfTheDayDoesNotDrawItAgain() {
        Scenario s = scenario(4);
        s.day(DAY, 7);
        GroupDto g = enabled(groups.create(s.a, "Operativo", s.postIds().subList(0, 3), "coord"));
        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));
        Map<UUID, UUID> after = s.effective();
        g = groups.update(g.id(), g.version(), "Operativo", s.postIds(), "coord", s.a.id);
        assertEquals(Outcome.NOTHING, draws.execute(g.id(), "D:" + DAY, at(DAY, 6).plusSeconds(600)));
        assertEquals(after, s.effective());
    }

    @Test @TestTransaction
    void aPostThatChangesGroupTheSameDayIsNotDrawnTwice() {
        Scenario s = scenario(6);
        s.day(DAY, 7);
        List<UUID> ids = s.postIds();
        GroupDto one = enabled(groups.create(s.a, "Uno", ids.subList(0, 3), "coord"));
        assertEquals(Outcome.APPLIED, draws.execute(one.id(), "D:" + DAY, at(DAY, 6)));
        Map<UUID, UUID> after = s.effective();
        groups.update(one.id(), one.version(), "Uno", ids.subList(0, 2), "coord", s.a.id);
        GroupDto two = enabled(groups.create(s.a, "Dos", List.of(ids.get(2), ids.get(3), ids.get(4)), "coord"));
        assertEquals(Outcome.APPLIED, draws.execute(two.id(), "D:" + DAY, at(DAY, 6).plusSeconds(300)));
        assertEquals(after.get(ids.get(2)), s.effective().get(ids.get(2)), "el puesto ya sorteado conserva su resultado");
        assertNotEquals(after.get(ids.get(3)), s.effective().get(ids.get(3)));
    }

    // ---------------------------------------------------------------- ejecución

    @Test @TestTransaction
    void onlyTheEffectiveAgentOfTheMembersChangesAndTheBasePlanStays() {
        Scenario s = scenario(5);
        s.day(DAY, 7); s.day(DAY.plusDays(1), 7);
        List<UUID> members = s.postIds().subList(0, 4);
        GroupDto g = enabled(groups.create(s.a, "Operativo", members, "coord"));
        List<String> planBefore = s.plannedRows();
        Map<UUID, UUID> before = s.effective();
        assertEquals(1, draws.dueGroups(at(DAY, 6)).stream().filter(d -> d.groupId().equals(g.id())).count(), "una vez por grupo, no por punto");

        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));

        Map<UUID, UUID> after = s.effective();
        for (UUID post : members) assertNotEquals(before.get(post), after.get(post));
        assertEquals(members.stream().map(before::get).collect(Collectors.toSet()), members.stream().map(after::get).collect(Collectors.toSet()), "cobertura completa");
        assertEquals(before.get(s.postIds().get(4)), after.get(s.postIds().get(4)), "un puesto fuera del grupo no se toca");
        assertEquals(planBefore, s.plannedRows(), "turnos, horarios y agente planificado iguales");
        assertEquals("PUBLISHED", s.plan.status);
        assertTrue(s.assignments(DAY.plusDays(1)).stream().allMatch(x -> x.actualEmployeeId == null), "los demás días no cambian");
        DrawEntities.Draw d = DrawEntities.Draw.find("instanceCountryId=?1 and drawGroupId=?2", tenant.instanceCountryId(), g.id()).firstResult();
        assertNull(d.pointId, "un sorteo entre puntos no pertenece a un punto");
        List<DrawEntities.Entry> entries = DrawEntities.Entry.list("instanceCountryId=?1 and drawId=?2", tenant.instanceCountryId(), d.id);
        assertEquals(Set.of(s.a.id, s.b.id), entries.stream().map(e -> e.toPointId).collect(Collectors.toSet()));
        assertEquals(Outcome.NOTHING, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)), "un resultado por grupo y día");
        assertEquals(after, s.effective());
    }

    @Test @TestTransaction
    void theEarliestShiftOfTheGroupTriggersOnce() {
        Scenario s = scenario(4);
        s.dayAt(DAY, Map.of(0, 7, 1, 6, 2, 7, 3, 6));                              // Patio 1 a las 07:00, Patio 2 a las 06:00
        GroupDto g = enabled(groups.create(s.a, "Operativo", s.postIds(), "coord"));
        assertTrue(draws.dueGroups(at(DAY, 5).minusSeconds(60)).stream().noneMatch(d -> d.groupId().equals(g.id())));
        assertEquals(1, draws.dueGroups(at(DAY, 5)).stream().filter(d -> d.groupId().equals(g.id())).count());
        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY, at(DAY, 5)));
        assertTrue(draws.dueGroups(at(DAY, 6)).stream().noneMatch(d -> d.groupId().equals(g.id())), "Patio 1 no dispara otro sorteo");
    }

    @Test @TestTransaction
    void dayAndNightAreDrawnApartAndAGroupWithoutSolutionStays() {
        Scenario s = scenario(4);
        s.dayAt(DAY, Map.of(0, 7, 1, 7, 2, 19, 3, 19));
        List<UUID> ids = s.postIds();
        Map<UUID, UUID> before = s.effective();
        absent(before.get(ids.get(2)), at(DAY, 19), at(DAY, 19).plusSeconds(43200));
        GroupDto g = enabled(groups.create(s.a, "Operativo", ids, "coord"));
        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));
        Map<UUID, UUID> after = s.effective();
        assertEquals(before.get(ids.get(0)), after.get(ids.get(1)));
        assertEquals(before.get(ids.get(1)), after.get(ids.get(0)));
        assertEquals(before.get(ids.get(2)), after.get(ids.get(2)));
        assertEquals(before.get(ids.get(3)), after.get(ids.get(3)));
        DrawEntities.Draw d = DrawEntities.Draw.find("instanceCountryId=?1 and drawGroupId=?2", tenant.instanceCountryId(), g.id()).firstResult();
        assertEquals("GRUPOS_SIN_SORTEO=1", d.reason);
    }

    @Test @TestTransaction
    void aDisabledGroupDoesNotRun() {
        Scenario s = scenario(2);
        s.day(DAY, 7);
        GroupDto g = enabled(groups.create(s.a, "Operativo", s.postIds(), "coord"));
        groups.setEnabled(g.id(), g.version(), false, WHY, "coord", s.a.id);
        assertTrue(draws.dueGroups(at(DAY, 6)).stream().noneMatch(d -> d.groupId().equals(g.id())));
        assertEquals(Outcome.NOTHING, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));
    }

    @Test @TestTransaction
    void anUnpublishedPlanIsRetriedAndThenClosedWithoutChanges() {
        Scenario s = scenario(2);
        s.day(DAY, 7);
        s.plan.status = "DRAFT"; em.flush();
        Map<UUID, UUID> before = s.effective();
        GroupDto g = enabled(groups.create(s.a, "Operativo", s.postIds(), "coord"));
        assertEquals(Outcome.RETRY, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));
        assertEquals(Outcome.SKIPPED, draws.execute(g.id(), "D:" + DAY, at(DAY, 7).minusSeconds(1800)));
        assertEquals(before, s.effective());
    }

    @Test @TestTransaction
    void aPointThatMovedToAnotherCompanyStopsParticipating() {
        Scenario s = scenario(4);
        s.day(DAY, 7);
        List<UUID> ids = s.postIds();                                            // 0 y 2 en Patio 1; 1 y 3 en Patio 2
        GroupDto g = enabled(groups.create(s.a, "Operativo", ids, "coord"));
        s.b.companyId = point().companyId; em.flush();
        Map<UUID, UUID> before = s.effective();
        assertEquals(Outcome.APPLIED, draws.execute(g.id(), "D:" + DAY, at(DAY, 6)));
        assertEquals(before.get(ids.get(1)), s.effective().get(ids.get(1)));
        assertEquals(before.get(ids.get(3)), s.effective().get(ids.get(3)));
        assertEquals(before.get(ids.get(0)), s.effective().get(ids.get(2)));
    }

    // ---------------------------------------------------------------- datos

    private static Instant at(LocalDate day, int hour) { return day.atTime(hour, 0).atZone(ZONE).toInstant(); }

    private void assertConflict(org.junit.jupiter.api.function.Executable call) {
        assertEquals(409, assertThrows(WebApplicationException.class, call).getResponse().getStatus());
    }
    private GroupDto enabled(GroupDto g) { return groups.setEnabled(g.id(), g.version(), true, WHY, "coord", null); }
    private void changedAt(GroupDto g, Instant when) { groups.require(g.id()).effectiveAfter = when; em.flush(); }

    /** Dos puntos del mismo cliente con los puestos alternados (par: Patio 1, impar: Patio 2) y un agente por puesto. */
    private Scenario scenario(int posts) { return new Scenario(posts); }

    private final class Scenario {
        final PointEntity a = point(), b = sibling(a, "Patio 2");
        final AssignmentPlanEntity plan = new AssignmentPlanEntity();
        final List<PostEntity> posts = new ArrayList<>();
        final List<EmployeeOperationalSnapshot> people = new ArrayList<>();

        Scenario(int n) {
            plan.instanceCountryId = tenant.instanceCountryId(); plan.companyId = a.companyId;
            plan.weekStart = DAY.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); plan.status = "PUBLISHED"; plan.persist();
            for (int i = 0; i < n; i++) { posts.add(post(i % 2 == 0 ? a : b)); people.add(employee(a.companyId, "Agente " + i)); }
        }
        List<UUID> postIds() { return posts.stream().map(p -> p.id).toList(); }
        void day(LocalDate day, int hour) {
            Map<Integer, Integer> hours = new HashMap<>();
            for (int i = 0; i < posts.size(); i++) hours.put(i, hour);
            dayAt(day, hours);
        }
        void dayAt(LocalDate day, Map<Integer, Integer> hourByPost) {
            hourByPost.forEach((i, hour) -> {
                ShiftOccurrenceEntity s = new ShiftOccurrenceEntity(); s.instanceCountryId = tenant.instanceCountryId(); s.postId = posts.get(i).id;
                s.startsAt = at(day, hour); s.endsAt = s.startsAt.plusSeconds(43200); s.required = true; s.localDate = day;
                s.shiftCode = hour >= 18 ? "NIGHT" : "DAY"; s.shiftName = hour >= 18 ? "Nocturno" : "Diurno"; s.persist();
                OperationalAssignmentEntity x = new OperationalAssignmentEntity(); x.instanceCountryId = tenant.instanceCountryId();
                x.assignmentPlanId = plan.id; x.shiftOccurrenceId = s.id; x.employeeId = people.get(i).employeeId; x.status = "PUBLISHED"; x.persist();
            });
            em.flush();
        }
        List<ShiftOccurrenceEntity> shifts() {
            return ShiftOccurrenceEntity.list("instanceCountryId=?1 and postId in ?2 order by startsAt,id", tenant.instanceCountryId(), postIds());
        }
        List<OperationalAssignmentEntity> assignments(LocalDate day) {
            List<UUID> ids = shifts().stream().filter(x -> x.localDate.equals(day)).map(x -> x.id).toList();
            return OperationalAssignmentEntity.list("instanceCountryId=?1 and shiftOccurrenceId in ?2 order by id", tenant.instanceCountryId(), ids);
        }
        /** Puesto → agente efectivo del día. */
        Map<UUID, UUID> effective() {
            Map<UUID, UUID> postByShift = shifts().stream().collect(Collectors.toMap(x -> x.id, x -> x.postId));
            return assignments(DAY).stream().collect(Collectors.toMap(x -> postByShift.get(x.shiftOccurrenceId), OperationalAssignmentEntity::effectiveEmployeeId));
        }
        /** Lo que el sorteo nunca puede cambiar. */
        List<String> plannedRows() {
            List<String> rows = new ArrayList<>();
            for (ShiftOccurrenceEntity x : shifts()) rows.add(x.id + "|" + x.postId + "|" + x.localDate + "|" + x.startsAt + "|" + x.endsAt + "|" + x.shiftCode + "|" + x.required);
            for (LocalDate d : List.of(DAY, DAY.plusDays(1)))
                for (OperationalAssignmentEntity x : assignments(d)) rows.add(x.id + "|" + x.assignmentPlanId + "|" + x.shiftOccurrenceId + "|" + x.employeeId);
            return rows;
        }
    }

    private void absent(UUID employee, Instant from, Instant to) {
        EmployeeUnavailabilitySnapshot u = new EmployeeUnavailabilitySnapshot(); u.instanceCountryId = tenant.instanceCountryId(); u.employeeId = employee;
        u.type = "VACATION"; u.sourceStatus = "ACTIVE"; u.startsAt = from; u.endsAt = to; u.updatedFromSourceAt = Instant.now(); u.persist(); em.flush();
    }
    private PostEntity post(PointEntity point) {
        PostEntity p = new PostEntity(); p.instanceCountryId = tenant.instanceCountryId(); p.pointId = point.id;
        p.code = "SG-" + UUID.randomUUID(); p.name = "Acceso"; p.format = "12H"; p.fhe = BigDecimal.ONE; p.tier = "I";
        p.commercialStatus = "ACTIVE"; p.configStatus = "READY"; p.persist();
        turn(p, "DAY", "Diurno", 7, 127); turn(p, "NIGHT", "Nocturno", 19, 127); return p;
    }
    private void turn(PostEntity post, String code, String name, int hour, int days) {
        PostShiftTemplate t = new PostShiftTemplate(); t.instanceCountryId = tenant.instanceCountryId(); t.postId = post.id; t.shiftCode = code; t.shiftName = name;
        t.startTime = LocalTime.of(hour, 0); t.endTime = LocalTime.of((hour + 12) % 24, 0); t.dayMask = days; t.active = true; t.commercialVersion = "TEST"; t.persist();
    }
    /** Deja al puesto solo con ese turno. */
    private void only(PostEntity post, String code, String name, int days) {
        PostShiftTemplate.delete("instanceCountryId=?1 and postId=?2", tenant.instanceCountryId(), post.id);
        turn(post, code, name, 7, days); em.flush();
    }
    private DrawEntities.Draw result(GroupDto g) {
        return DrawEntities.Draw.find("instanceCountryId=?1 and drawGroupId=?2", tenant.instanceCountryId(), g.id()).firstResult();
    }
    private Map<UUID, String> omitted(GroupDto g) {
        return draws.runs(g.id()).getFirst().omitted().stream().collect(Collectors.toMap(o -> o.postId(), o -> o.reason()));
    }
    private PointEntity point() {
        String code = UUID.randomUUID().toString().substring(0, 20);
        Company company = new Company(); company.instanceCountryId = tenant.instanceCountryId(); company.code = code; company.name = "Compañía " + code;
        company.status = "ACTIVE"; company.sourceSystem = "TEST"; company.companyType = "SECURITY"; company.versionNumber = 1; company.persist();
        ClientEntity client = new ClientEntity(); client.instanceCountryId = tenant.instanceCountryId(); client.code = code;
        client.name = "Cliente prueba"; client.commercialStatus = "ACTIVE"; client.sourceSystem = "TEST"; client.persist();
        ServiceEntity service = new ServiceEntity(); service.instanceCountryId = tenant.instanceCountryId(); service.code = code;
        service.name = "Servicio prueba"; service.clientId = client.id; service.clientName = client.name;
        service.commercialStatus = "ACTIVE"; service.configStatus = "READY"; service.sourceSystem = "TEST"; service.persist();
        return point(service.id, company.id, "Patio 1");
    }
    private PointEntity sibling(PointEntity of, String name) { return point(of.serviceId, of.companyId, name); }
    private PointEntity point(UUID service, UUID company, String name) {
        PointEntity p = new PointEntity(); p.instanceCountryId = tenant.instanceCountryId(); p.code = UUID.randomUUID().toString().substring(0, 20);
        p.name = name; p.serviceId = service; p.companyId = company; p.clientName = "Cliente prueba"; p.province = "Guayas"; p.city = "Guayaquil";
        p.status = "ACTIVE"; p.operationalAssignmentStatus = "ASSIGNED"; p.persist(); em.flush(); return p;
    }
    private EmployeeOperationalSnapshot employee(UUID company, String name) {
        EmployeeOperationalSnapshot e = new EmployeeOperationalSnapshot(); e.instanceCountryId = tenant.instanceCountryId();
        e.employeeId = UUID.randomUUID(); e.companyId = company; e.fullName = name; e.roleCode = "AGENTE_SEGURIDAD";
        e.employmentStatus = "ACTIVE"; e.idScore = BigDecimal.ONE; e.updatedFromSourceAt = Instant.now(); e.persist(); return e;
    }
}
