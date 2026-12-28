package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.draw.DrawEntities;
import com.cajamarca.sgi.comando.draw.PositionDrawGroupService;
import com.cajamarca.sgi.comando.draw.PositionDrawGroupService.GroupDto;
import com.cajamarca.sgi.comando.draw.PositionDrawService;
import com.cajamarca.sgi.comando.draw.PositionDrawService.Outcome;
import com.cajamarca.sgi.comando.operation.IncidentCoverageRolePolicy;
import com.cajamarca.sgi.comando.operations.*;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.arc.ClientProxy;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Sorteo automático de puestos contra PostgreSQL con la hora simulada: hace lo mismo que PositionDrawScheduler en cada
 * minuto (buscar los sorteos que tocan y ejecutarlos), pero con la hora de la prueba. Comprueba que Asignaciones, lo
 * publicado, los horarios, la rotación y la proyección de 56 días quedan iguales, y que una configuración por punto
 * anterior a V254 sigue sorteándose después de migrar. Las líneas «[EVIDENCIA]» son el antes y el después.
 *
 * <p>La proyección abre sus propias transacciones: esas pruebas confirman sus datos (Compañía de prueba con código
 * aleatorio, en una fecha lejana y al azar) y dejan el sorteo desactivado al terminar.
 */
@QuarkusTest
class PositionDrawAutomaticTest {
    @Inject com.cajamarca.sgi.comando.smc.SkillProfiles skillProfiles;
    @Inject TenantContext tenant; @Inject EntityManager em; @Inject ObjectMapper mapper;
    @Inject AssignmentPublicationService publications; @Inject PointResponsibilityService responsibilities;
    @Inject AssignmentOverlapGuard overlapGuard;
    @Inject PositionDrawService draws; @Inject PositionDrawGroupService groups;

    private static final ZoneId ZONE = AssignmentPublicationService.ZONE;
    private static final String DAY = "D12", NIGHT = "N12";

    @AfterEach void resetClock() { ClientProxy.unwrap(publications).clock = Clock.systemUTC(); }

    // ---------------------------------------------------------------- 56 días

    @Test
    void fiftySixDaysOfAutomaticDrawsLeaveAssignmentsPublicationAndProjectionIntact() {
        LocalDate day1 = randomMonday();
        clock(day1.atTime(5, 0));
        World w = tx(() -> world(day1));
        AssignmentResource r = resource(w.company);
        UUID planId = planAndPublish56(w, r, day1);
        GroupDto g = tx(() -> groups.create(PointEntity.findById(w.pointA), "Sorteo entre puntos", w.members(), "coord"));
        tx(() -> groups.setEnabled(g.id(), g.version(), true, "Prueba automática", "coord", null));
        try {
            // Día 2: un minuto a la vez, desde 77 minutos antes del primer turno hasta después de su inicio.
            LocalDate day2 = day1.plusDays(1);
            Map<UUID, Slot> published = slots(w);
            Map<String, String> plansBefore = plans(w);
            Map<String, Integer> versionsBefore = versions(w);
            List<Integer> fired = new ArrayList<>();
            for (int before = 77; before >= -5; before--) if (tick(g.id(), day2, before).contains(Outcome.APPLIED)) fired.add(before);
            assertEquals(List.of(75), fired, "se ejecuta una sola vez, 75 minutos antes del primer turno");
            Map<UUID, Slot> drawn = slots(w);
            assertOnlyTheDayWasDrawn(w, published, drawn, day2);
            print("Sorteo automático simulado a las 05:45 (primer turno 07:00)", w, published, drawn, day2);
            assertEquals(plansBefore, plans(w), "plan, estado y foto publicada iguales");
            versionsBefore.merge(monday(day2).toString(), 1, Integer::sum);
            assertEquals(versionsBefore, versions(w), "queda una versión más en el historial de esa semana, y solo de esa");

            // Proyección con el sorteo del día ya hecho: guardar sin editar no proyecta nada.
            clock(day2.atTime(6, 30));
            AssignmentResource.ProjectionResponse none = r.project(planId);
            assertEquals(0, none.rows() + none.assigned() + none.removed() + none.failed(), () -> "el sorteo no cuenta como edición: " + none);

            // El coordinador cambia a una persona el día 10 (posición 2, la misma del día sorteado): se repite su cambio, no el sorteo.
            LocalDate day10 = day1.plusDays(9);
            tx(() -> { assign(r, w, w.a1, DAY, day10, w.eva); return null; });
            AssignmentResource.ProjectionResponse edited = r.project(planId);
            assertEquals(0, edited.failed(), () -> edited.problems().toString());
            assertEquals(6, edited.assigned(), "días 18, 26, 34, 42 y 50, y el día 57 que entra al horizonte");
            assertEquals(0, edited.removed());
            assertTrue(r.publishHorizon(planId).weeks().stream().noneMatch(x -> "ERROR".equals(x.result())));
            Map<UUID, Slot> base = slots(w);
            for (Slot s : base.values()) {
                Slot old = drawn.get(s.shift);
                if (old == null) continue;
                boolean change = s.post.equals(w.a1) && s.code.equals(DAY) && !s.day.isBefore(day10) && position(day1, s.day) == 2;
                assertEquals(change ? w.eva : old.effective, s.effective, "Proyección, " + s.day + " " + s.code);
            }
            System.out.printf("[EVIDENCIA] Proyección tras el sorteo: sin editar cambia 0 celdas; una edición el %s se repite en sus 5 fechas siguientes y ninguna toma al agente sorteado.%n", day10);

            // Días 3 a 56: cada uno con su sorteo; antes y después de cada uno solo puede cambiar ese día.
            plansBefore = plans(w);
            int applied = 0, skipped = 0;
            for (int n = 3; n <= 56; n++) {
                LocalDate day = day1.plusDays(n - 1);
                Map<UUID, Slot> before = slots(w);
                List<Outcome> out = new ArrayList<>();
                for (int minutes : new int[]{76, 75, 60, 59, 45, 31, 30, 29, 1, 0, -60}) out.addAll(tick(g.id(), day, minutes));
                Map<UUID, Slot> after = slots(w);
                if (position(day1, day) <= 6) {
                    assertEquals(List.of(Outcome.APPLIED), out, "Día " + n);
                    assertOnlyTheDayWasDrawn(w, before, after, day);
                    applied++;
                } else {                                                          // días libres del 6-2: hay turno y nadie asignado
                    assertTrue(out.contains(Outcome.SKIPPED) && !out.contains(Outcome.APPLIED), "Día " + n + ": " + out);
                    assertEquals(before, after, "sin agentes no cambia nada");
                    skipped++;
                }
            }
            Map<UUID, Slot> end = slots(w);
            assertEquals(base.keySet(), end.keySet(), "mismos turnos");
            for (Slot s : end.values()) assertEquals(base.get(s.shift).planned(), s.planned(), "horario, turno y agente planificado iguales");
            assertEquals(plansBefore, plans(w), "las ocho semanas siguen publicadas con la misma foto inicial");
            List<UUID> people = w.people();
            assertTrue(tx(() -> overlapGuard.find(people, at(day1, 0), at(day1.plusDays(60), 0))).isEmpty(), "nadie queda en dos turnos que se cruzan");
            assertEquals(base.values().stream().filter(s -> s.effective != null).count(), end.values().stream().filter(s -> s.effective != null).count(), "misma cobertura");
            assertEquals(1 + applied, tx(() -> DrawEntities.Draw.count("instanceCountryId=?1 and drawGroupId=?2 and status='APPLIED'", tenant.instanceCountryId(), g.id())).intValue());
            System.out.printf("[EVIDENCIA] 56 días: %d sorteos aplicados, %d días sin agentes (libres del 6-2), %d turnos revisados; horario, turno y agente planificado: 0 cambios; cobertura %d de %d antes y después.%n",
                1 + applied, skipped, end.size(), end.values().stream().filter(s -> s.effective != null).count(), end.size());
        } finally { disable(g.id()); }
    }

    // ---------------------------------------------------------------- turnos ya sorteados frente a proyectar y publicar

    /** El sorteo de la mañana ya resolvió la noche: editar otra fecha de esa fila y publicar no lo deshace ni deja el turno vacío. */
    @Test
    void publishingAnotherDateOfTheRowKeepsTheNightShiftAlreadyDrawn() {
        drawnDay((w, r, planId, day1, day2, drawn) -> {
            LocalDate day10 = day1.plusDays(9);
            tx(() -> { assign(r, w, w.a1, NIGHT, day10, w.eva); return null; });
            AssignmentResource.ProjectionResponse p = r.project(planId);
            publish(r, planId);
            Map<UUID, Slot> after = slots(w);
            print("Publicar el mismo día del sorteo, editando otra fecha de A1 nocturno", w, drawn, after, day2);
            assertEquals(0, p.failed(), () -> p.problems().toString());
            assertEquals(6, p.assigned(), "días 18, 26, 34, 42 y 50, y el día 57 que entra al horizonte");
            assertProjected(w, drawn, after, day1, Map.of(new Row(w.a1, NIGHT), w.eva), day10, Map.of());
        });
    }

    /** Un cambio manual en el turno sorteado manda sobre el sorteo, y se proyecta como siempre. Un puesto fuera del sorteo no se ve afectado. */
    @Test
    void manualChangesAndPostsOutsideTheDrawAreProjectedAsAlways() {
        drawnDay((w, r, planId, day1, day2, drawn) -> {
            LocalDate day10 = day1.plusDays(9);
            tx(() -> { assign(r, w, w.b1, NIGHT, day2, w.eva); assign(r, w, w.c, DAY, day10, w.fabi); return null; });
            AssignmentResource.ProjectionResponse p = r.project(planId);
            publish(r, planId);
            Map<UUID, Slot> after = slots(w);
            print("Cambio manual de B1 nocturno después del sorteo", w, drawn, after, day2);
            assertEquals(0, p.failed(), () -> p.problems().toString());
            assertProjected(w, drawn, after, day1, Map.of(new Row(w.b1, NIGHT), w.eva, new Row(w.c, DAY), w.fabi), day10, Map.of(shiftOf(drawn, w.b1, NIGHT, day2), w.eva));
        });
    }

    /** La cobertura de Consola, sobre un turno sorteado y sobre uno sin sortear, se conserva al proyectar y publicar. */
    @Test
    void consoleCoverageIsKeptOnDrawnAndUndrawnShifts() {
        drawnDay((w, r, planId, day1, day2, drawn) -> {
            LocalDate day4 = day1.plusDays(3), day10 = day1.plusDays(9);
            UUID tonight = shiftOf(drawn, w.a1, NIGHT, day2), later = shiftOf(drawn, w.a1, NIGHT, day4);
            tx(() -> r.assignIncidentCoverage(w.pointA, w.a1, tonight, w.eva, "Consola · Inasistencia · PRUEBA"));
            tx(() -> r.assignIncidentCoverage(w.pointA, w.a1, later, w.eva, "Consola · Inasistencia · PRUEBA"));
            tx(() -> { assign(r, w, w.a1, NIGHT, day10, w.fabi); return null; });
            AssignmentResource.ProjectionResponse p = r.project(planId);
            publish(r, planId);
            Map<UUID, Slot> after = slots(w);
            print("Cobertura de Consola en A1 nocturno después del sorteo", w, drawn, after, day2);
            assertEquals(0, p.failed(), () -> p.problems().toString());
            assertProjected(w, drawn, after, day1, Map.of(new Row(w.a1, NIGHT), w.fabi), day10, Map.of(tonight, w.eva, later, w.eva));
        });
    }

    private record Row(UUID post, String code) {}
    private interface DrawnDay { void run(World w, AssignmentResource r, UUID planId, LocalDate day1, LocalDate day2, Map<UUID, Slot> drawn); }

    /** Ocho semanas publicadas y el sorteo del día 2 ya aplicado; son las 09:00: el diurno empezó y el nocturno todavía se puede editar. */
    private void drawnDay(DrawnDay work) {
        LocalDate day1 = randomMonday(), day2 = day1.plusDays(1);
        clock(day1.atTime(5, 0));
        World w = tx(() -> world(day1));
        AssignmentResource r = resource(w.company);
        UUID planId = planAndPublish56(w, r, day1);
        GroupDto g = tx(() -> groups.create(PointEntity.findById(w.pointA), "Sorteo del día", w.members(), "coord"));
        tx(() -> groups.setEnabled(g.id(), g.version(), true, "Prueba automática", "coord", null));
        try {
            Map<UUID, Slot> before = slots(w);
            assertEquals(List.of(Outcome.APPLIED), tick(g.id(), day2, 60));
            Map<UUID, Slot> drawn = slots(w);
            assertOnlyTheDayWasDrawn(w, before, drawn, day2);
            clock(day2.atTime(9, 0));
            work.run(w, r, planId, day1, day2, drawn);
        } finally { disable(g.id()); }
    }
    private void publish(AssignmentResource r, UUID planId) {
        AssignmentResource.HorizonPublishResponse published = r.publishHorizon(planId);
        assertTrue(published.weeks().stream().noneMatch(x -> "ERROR".equals(x.result())), () -> published.weeks().toString());
        assertEquals(List.of(), published.problems(), "ninguna celda vaciada al publicar");
    }
    private static UUID shiftOf(Map<UUID, Slot> slots, UUID post, String code, LocalDate day) {
        return slots.values().stream().filter(s -> s.post.equals(post) && s.code.equals(code) && s.day.equals(day)).findFirst().orElseThrow().shift;
    }
    /** Solo cambian las filas editadas (posición 2, desde la fecha de la edición) y los turnos indicados; todo lo demás queda como lo dejó el sorteo. */
    private void assertProjected(World w, Map<UUID, Slot> drawn, Map<UUID, Slot> after, LocalDate day1, Map<Row, UUID> edited, LocalDate from, Map<UUID, UUID> exact) {
        for (Slot old : drawn.values()) {
            Slot now = after.get(old.shift);
            UUID edit = edited.get(new Row(old.post, old.code));
            UUID expected = exact.containsKey(old.shift) ? exact.get(old.shift)
                : edit != null && !old.day.isBefore(from) && position(day1, old.day) == 2 ? edit : old.effective;
            assertEquals(w.name(expected), w.name(now.effective), w.label(old.post) + " " + old.code + " " + old.day);
            assertEquals(List.of(old.from, old.to, old.required), List.of(now.from, now.to, now.required), "horario igual");
        }
        assertTrue(tx(() -> overlapGuard.find(w.people(), at(day1, 0), at(day1.plusDays(60), 0))).isEmpty(), "nadie en dos turnos que se cruzan");
    }

    // ---------------------------------------------------------------- continuidad: configuración por punto anterior a V254

    @Test @TestTransaction
    void aDrawConfiguredByPointBeforeV254KeepsRunningAfterTheMigration() throws Exception {
        LocalDate day1 = LocalDate.of(2098, 1, 7);                                // martes; el 8 sigue en la misma semana
        World w = world(day1);
        UUID ic = tenant.instanceCountryId(), other = point(w.service, w.company, "Patio 3").id;
        UUID o1 = post(other, false), o2 = post(other, false);
        AssignmentPlanEntity plan = new AssignmentPlanEntity(); plan.instanceCountryId = ic; plan.companyId = w.company;
        plan.weekStart = monday(day1); plan.status = "PUBLISHED"; plan.persist();
        Map<UUID, UUID> agent = Map.of(w.a1, w.ana, w.a2, w.beto, w.c, w.carla);
        for (LocalDate d : List.of(day1, day1.plusDays(1))) agent.forEach((post, person) -> assignment(plan, shift(post, d), person));
        em.flush();

        String s = "draw_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        String v254 = Files.readString(Path.of("src/main/resources/db/migration/V254__position_draw_group.sql"));
        String v255 = Files.readString(Path.of("src/main/resources/db/migration/V255__position_draw_omitted_posts.sql"));
        UUID done = UUID.randomUUID();
        em.unwrap(org.hibernate.Session.class).doWork(connection -> { try (var st = connection.createStatement()) {
            // Tablas como estaban antes de V254, con un sorteo activo (tres puestos), otro inactivo y un día ya resuelto.
            st.execute(beforeV254(s));
            st.execute(config(s, ic, w.pointA, true, "ana") + members(s, ic, w.pointA, w.a1, w.a2, w.c) + config(s, ic, other, false, "luis") + members(s, ic, other, o1, o2));
            st.execute("insert into " + s + ".shift_draw(id,instance_country_id,point_id,relevo_key,status,executed_at,relevo_starts_at,config_version,slot_count,executed_by,created_at,updated_at) values('"
                + done + "','" + ic + "','" + w.pointA + "','D:" + day1 + "','APPLIED',now(),now(),1,3,'SISTEMA:SORTEO',now(),now())");
            st.execute("set local search_path to " + s + ",public");
            st.execute(v254);
            st.execute(v255);
            st.execute("set local search_path to public");
            // El resultado de la migración pasa a las tablas reales (solo en esta transacción) para que lo use el motor.
            for (String table : List.of("position_draw_group", "position_draw_group_post", "position_draw_group_history", "shift_draw")) {
                String cols;
                try (var rs = st.executeQuery("select string_agg(quote_ident(column_name),',') from information_schema.columns where table_schema='" + s + "' and table_name='" + table + "'")) {
                    rs.next(); cols = rs.getString(1);
                }
                st.execute("insert into public." + table + "(" + cols + ") select " + cols + " from " + s + "." + table);
            }
        } });
        em.clear();

        DrawEntities.Group g = DrawEntities.Group.find("instanceCountryId=?1 and legacyPointId=?2", ic, w.pointA).firstResult();
        DrawEntities.Group off = DrawEntities.Group.find("instanceCountryId=?1 and legacyPointId=?2", ic, other).firstResult();
        assertTrue(g.enabled, "el sorteo activo sigue activo");
        assertFalse(off.enabled, "el inactivo sigue inactivo");
        assertEquals(Set.of(w.a1, w.a2, w.c), memberIds(g.id), "mismos puestos");
        assertEquals(Set.of(o1, o2), memberIds(off.id));
        assertEquals(List.of(done), draws.runs(g.id).stream().map(x -> x.id()).toList(), "el resultado anterior se conserva en el historial");
        assertTrue(groups.history(g.id).stream().anyMatch(h -> "MIGRATED".equals(h.action())));

        assertEquals(List.of(), tick(g.id, day1, 60), "el día que ya se sorteó por punto no se repite");
        Map<UUID, UUID> before = effective(day1.plusDays(1), agent.keySet());
        assertEquals(List.of(Outcome.APPLIED), tick(g.id, day1.plusDays(1), 60), "el siguiente día se sortea solo, sin volver a configurar");
        Map<UUID, UUID> after = effective(day1.plusDays(1), agent.keySet());
        agent.keySet().forEach(p -> assertNotEquals(before.get(p), after.get(p)));
        assertEquals(new HashSet<>(before.values()), new HashSet<>(after.values()));
        assertEquals(List.of(), tick(off.id, day1.plusDays(1), 60));
        System.out.println("[EVIDENCIA] Migración: sorteo por punto activo -> grupo activo con sus 3 puestos; inactivo sigue inactivo; el día ya sorteado no se repite y el siguiente se sorteó solo.");
    }

    // ---------------------------------------------------------------- reloj y ejecución

    /** Un ciclo del proceso automático a `minutes` minutos del primer turno (07:00) de ese día. */
    private List<Outcome> tick(UUID group, LocalDate day, int minutes) {
        LocalDateTime when = day.atTime(7, 0).minusMinutes(minutes);
        clock(when);
        Instant now = when.atZone(ZONE).toInstant();
        return draws.dueGroups(now).stream().filter(d -> d.groupId().equals(group)).map(d -> draws.execute(d.groupId(), d.relevoKey(), now)).toList();
    }
    private void clock(LocalDateTime when) { ClientProxy.unwrap(publications).clock = Clock.fixed(when.atZone(ZONE).toInstant(), ZONE); }
    private static Instant at(LocalDate day, int hour) { return day.atTime(hour, 0).atZone(ZONE).toInstant(); }
    private static LocalDate monday(LocalDate d) { return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }
    private static LocalDate randomMonday() { return monday(LocalDate.of(2400, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(0, 200_000))); }
    private static int position(LocalDate day1, LocalDate day) { return CycleProjection.position(day1, day, 8); }
    private static <T> T tx(Supplier<T> work) { return QuarkusTransaction.requiringNew().call(work::get); }
    private void disable(UUID group) {
        tx(() -> { GroupDto g = groups.dto(groups.require(group), null); return groups.setEnabled(group, g.version(), false, "Fin de la prueba", "coord", null); });
    }

    // ---------------------------------------------------------------- comparación

    /** Un turno con su asignación. planned: todo lo que el sorteo nunca cambia. */
    private record Slot(UUID shift, LocalDate day, UUID post, String code, Instant from, Instant to, boolean required, UUID assignment, UUID plan, UUID employee, UUID effective) {
        List<Object> planned() { return Arrays.asList(shift, day, post, code, from, to, required, assignment, plan, employee); }
    }

    private Map<UUID, Slot> slots(World w) {
        return tx(() -> {
            UUID ic = tenant.instanceCountryId();
            List<ShiftOccurrenceEntity> shifts = ShiftOccurrenceEntity.list("instanceCountryId=?1 and postId in ?2", ic, w.posts());
            Map<UUID, OperationalAssignmentEntity> byShift = OperationalAssignmentEntity.<OperationalAssignmentEntity>list(
                "instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2", ic, shifts.stream().map(s -> s.id).toList())
                .stream().collect(Collectors.toMap(a -> a.shiftOccurrenceId, a -> a));
            Map<UUID, Slot> out = new HashMap<>();
            for (ShiftOccurrenceEntity s : shifts) {
                OperationalAssignmentEntity a = byShift.get(s.id);
                out.put(s.id, new Slot(s.id, s.localDate, s.postId, s.shiftCode, s.startsAt, s.endsAt, s.required, a == null ? null : a.id,
                    a == null ? null : a.assignmentPlanId, a == null ? null : a.employeeId, a == null ? null : a.effectiveEmployeeId()));
            }
            return out;
        });
    }

    private void assertOnlyTheDayWasDrawn(World w, Map<UUID, Slot> before, Map<UUID, Slot> after, LocalDate day) {
        assertEquals(before.keySet(), after.keySet(), "mismos turnos");
        for (Slot x : after.values()) {
            Slot old = before.get(x.shift);
            assertEquals(old.planned(), x.planned(), "horario, turno y agente planificado iguales");
            if (x.day.equals(day) && w.members().contains(x.post)) assertNotEquals(old.effective, x.effective, "todo agente del grupo cambia de puesto");
            else assertEquals(old.effective, x.effective, "otro día o un puesto fuera del sorteo: " + x.day);
        }
        for (String code : List.of(DAY, NIGHT)) assertEquals(people(before, w, day, code), people(after, w, day, code), "mismas personas en el turno " + code);
    }
    private static List<String> people(Map<UUID, Slot> slots, World w, LocalDate day, String code) {
        return slots.values().stream().filter(s -> s.day.equals(day) && s.code.equals(code) && w.members().contains(s.post)).map(s -> String.valueOf(s.effective)).sorted().toList();
    }
    private void print(String title, World w, Map<UUID, Slot> before, Map<UUID, Slot> after, LocalDate day) {
        System.out.println("[EVIDENCIA] " + title + " - " + day);
        System.out.println("[EVIDENCIA] puesto | punto | turno | planificado | cubría antes | cubre después");
        before.values().stream().filter(s -> s.day.equals(day)).sorted(Comparator.comparing((Slot s) -> s.code).thenComparing(s -> w.label(s.post)))
            .forEach(s -> System.out.println("[EVIDENCIA] " + w.label(s.post) + " | " + s.code + " | " + w.name(s.employee) + " | " + w.name(s.effective) + " | " + w.name(after.get(s.shift).effective)));
    }
    /** Estado y foto inicial de cada semana: no cambian con el sorteo. */
    private Map<String, String> plans(World w) {
        return tx(() -> AssignmentPlanEntity.<AssignmentPlanEntity>list("instanceCountryId=?1 and companyId=?2", tenant.instanceCountryId(), w.company).stream()
            .collect(Collectors.toMap(p -> p.weekStart.toString(), p -> p.status + "|" + p.publishedRequiredShifts + "|" + p.publishedAssignedShifts + "|" + p.publishedCoveragePct + "|" + p.publishedSnapshotJson)));
    }
    private Map<String, Integer> versions(World w) {
        return tx(() -> AssignmentPlanEntity.<AssignmentPlanEntity>list("instanceCountryId=?1 and companyId=?2", tenant.instanceCountryId(), w.company).stream()
            .collect(Collectors.toMap(p -> p.weekStart.toString(), p -> p.publicationVersion)));
    }

    // ---------------------------------------------------------------- datos

    /** Patio 1: A1, A2 y C (fuera del sorteo). Patio 2: B1. A1 y B1 tienen también turno nocturno. */
    private record World(UUID company, UUID service, UUID pointA, UUID a1, UUID a2, UUID b1, UUID c, UUID ana, UUID beto, UUID carla, UUID dario, UUID nora, UUID nilo, UUID eva, UUID fabi) {
        List<UUID> members() { return List.of(a1, a2, b1); }
        List<UUID> posts() { return List.of(a1, a2, b1, c); }
        List<UUID> people() { return List.of(ana, beto, carla, dario, nora, nilo, eva, fabi); }
        String label(UUID post) { return post.equals(a1) ? "A1 | Patio 1" : post.equals(a2) ? "A2 | Patio 1" : post.equals(b1) ? "B1 | Patio 2" : "C (fuera del sorteo) | Patio 1"; }
        String name(UUID p) {
            return p == null ? "(vacío)" : p.equals(ana) ? "Ana" : p.equals(beto) ? "Beto" : p.equals(carla) ? "Carla" : p.equals(dario) ? "Darío" : p.equals(nora) ? "Nora" : p.equals(nilo) ? "Nilo" : p.equals(eva) ? "Eva" : p.equals(fabi) ? "Fabi" : p.toString();
        }
    }

    /** Asigna las posiciones 1 a 6 del ciclo 6-2, proyecta y publica las ocho semanas como lo hace el coordinador. */
    private UUID planAndPublish56(World w, AssignmentResource r, LocalDate day1) {
        UUID planId = tx(() -> r.week(w.company, day1.toString(), null).plan().id());
        tx(() -> {
            for (int i = 0; i < 6; i++) {
                LocalDate d = day1.plusDays(i);
                assign(r, w, w.a1, DAY, d, w.ana); assign(r, w, w.a2, DAY, d, w.beto); assign(r, w, w.b1, DAY, d, w.carla); assign(r, w, w.c, DAY, d, w.dario);
                assign(r, w, w.a1, NIGHT, d, w.nora); assign(r, w, w.b1, NIGHT, d, w.nilo);
            }
            return null;
        });
        AssignmentResource.HorizonPublishResponse published = r.publishHorizon(planId);
        assertEquals(0, published.projection().failed(), () -> published.problems().toString());
        assertEquals(8, published.weeks().size());
        assertTrue(published.weeks().stream().allMatch(x -> "PUBLISHED".equals(x.result())), () -> published.weeks().toString());
        return planId;
    }
    private void assign(AssignmentResource r, World w, UUID post, String code, LocalDate day, UUID employee) {
        UUID ic = tenant.instanceCountryId();
        ShiftOccurrenceEntity s = ShiftOccurrenceEntity.<ShiftOccurrenceEntity>find("instanceCountryId=?1 and postId=?2 and localDate=?3 and shiftCode=?4", ic, post, day, code).singleResult();
        AssignmentPlanEntity plan = AssignmentPlanEntity.<AssignmentPlanEntity>find("instanceCountryId=?1 and companyId=?2 and weekStart=?3", ic, w.company, monday(day)).singleResult();
        try (var response = r.assign(new AssignmentResource.AssignRequest(plan.id, s.id, employee, null, "Cambio de planificación"))) {
            assertEquals(200, response.getStatus(), () -> String.valueOf(response.getEntity()));
        }
    }
    private Set<UUID> memberIds(UUID group) {
        return DrawEntities.GroupPost.<DrawEntities.GroupPost>list("instanceCountryId=?1 and groupId=?2", tenant.instanceCountryId(), group).stream().map(x -> x.postId).collect(Collectors.toSet());
    }
    private Map<UUID, UUID> effective(LocalDate day, Collection<UUID> posts) {
        UUID ic = tenant.instanceCountryId(); Map<UUID, UUID> out = new HashMap<>();
        for (ShiftOccurrenceEntity s : ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list("instanceCountryId=?1 and postId in ?2 and localDate=?3", ic, posts, day))
            out.put(s.postId, OperationalAssignmentEntity.<OperationalAssignmentEntity>find("instanceCountryId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'", ic, s.id).singleResult().effectiveEmployeeId());
        return out;
    }

    private World world(LocalDate day1) {
        UUID ic = tenant.instanceCountryId(); String code = "SA-" + UUID.randomUUID().toString().substring(0, 12);
        Company company = new Company(); company.instanceCountryId = ic; company.code = code; company.name = code; company.status = "ACTIVE";
        company.sourceSystem = "TEST"; company.companyType = "SECURITY"; company.versionNumber = 1; company.persist();
        ClientEntity client = new ClientEntity(); client.instanceCountryId = ic; client.code = code; client.name = "Cliente " + code;
        client.commercialStatus = "ACTIVE"; client.sourceSystem = "TEST"; client.persist();
        ServiceEntity service = new ServiceEntity(); service.instanceCountryId = ic; service.code = code; service.name = "Servicio " + code; service.clientId = client.id;
        service.clientName = client.name; service.commercialStatus = "ACTIVE"; service.configStatus = "READY"; service.sourceSystem = "TEST"; service.persist();
        UUID a = point(service.id, company.id, "Patio 1").id, b = point(service.id, company.id, "Patio 2").id;
        World w = new World(company.id, service.id, a, post(a, true), post(a, false), post(b, true), post(a, false),
            employee(company.id, "Ana"), employee(company.id, "Beto"), employee(company.id, "Carla"), employee(company.id, "Darío"),
            employee(company.id, "Nora"), employee(company.id, "Nilo"), employee(company.id, "Eva"), employee(company.id, "Fabi"));
        em.flush();
        return w;
    }
    private PointEntity point(UUID service, UUID company, String name) {
        PointEntity p = new PointEntity(); p.instanceCountryId = tenant.instanceCountryId(); p.code = UUID.randomUUID().toString().substring(0, 20);
        p.name = name; p.serviceId = service; p.companyId = company; p.clientName = "Cliente prueba"; p.province = "Guayas"; p.city = "Guayaquil";
        p.status = "ACTIVE"; p.operationalAssignmentStatus = "ASSIGNED"; p.persist(); return p;
    }
    private UUID post(UUID point, boolean night) {
        PostEntity p = new PostEntity(); p.instanceCountryId = tenant.instanceCountryId(); p.pointId = point; p.code = "SA-" + UUID.randomUUID().toString().substring(0, 12);
        p.name = "Acceso"; p.format = "24/7"; p.fhe = BigDecimal.ONE; p.tier = "I"; p.commercialStatus = "ACTIVE"; p.configStatus = "READY"; p.persist();
        template(p.id, DAY, "Diurno", 7); if (night) template(p.id, NIGHT, "Nocturno", 19);
        return p.id;
    }
    private void template(UUID post, String code, String name, int hour) {
        PostShiftTemplate t = new PostShiftTemplate(); t.instanceCountryId = tenant.instanceCountryId(); t.postId = post; t.shiftCode = code; t.shiftName = name;
        t.startTime = LocalTime.of(hour, 0); t.endTime = LocalTime.of((hour + 12) % 24, 0); t.dayMask = 127; t.active = true; t.commercialVersion = "TEST"; t.persist();
    }
    private UUID employee(UUID company, String name) {
        EmployeeOperationalSnapshot e = new EmployeeOperationalSnapshot(); e.instanceCountryId = tenant.instanceCountryId(); e.employeeId = UUID.randomUUID();
        e.companyId = company; e.fullName = name; e.roleCode = "AGENTE_SEGURIDAD"; e.employmentStatus = "ACTIVE"; e.idScore = BigDecimal.ONE;
        e.updatedFromSourceAt = Instant.now(); e.persist(); return e.employeeId;
    }
    private ShiftOccurrenceEntity shift(UUID post, LocalDate day) {
        ShiftOccurrenceEntity s = new ShiftOccurrenceEntity(); s.instanceCountryId = tenant.instanceCountryId(); s.postId = post; s.localDate = day;
        s.startsAt = at(day, 7); s.endsAt = at(day, 19); s.shiftCode = DAY; s.shiftName = "Diurno"; s.required = true; s.persist(); return s;
    }
    private void assignment(AssignmentPlanEntity plan, ShiftOccurrenceEntity s, UUID employee) {
        OperationalAssignmentEntity a = new OperationalAssignmentEntity(); a.instanceCountryId = tenant.instanceCountryId(); a.assignmentPlanId = plan.id;
        a.shiftOccurrenceId = s.id; a.employeeId = employee; a.status = "PUBLISHED"; a.persist();
    }

    private static String beforeV254(String s) {
        StringBuilder q = new StringBuilder("create schema " + s + ";");
        for (String t : List.of("point_draw_config", "point_draw_post", "point_draw_config_history", "shift_draw", "shift_draw_entry"))
            q.append("create table ").append(s).append('.').append(t).append(" (like public.").append(t).append(" including all);");
        return q + "alter table " + s + ".shift_draw drop column draw_group_id, drop column group_name, drop column membership_json, drop column omitted_json, alter column point_id set not null;"
            + "alter table " + s + ".shift_draw add unique (instance_country_id, point_id, relevo_key);"
            + "alter table " + s + ".shift_draw_entry drop column from_point_id, drop column to_point_id;";
    }
    private static String config(String s, UUID ic, UUID point, boolean enabled, String by) {
        return "insert into " + s + ".point_draw_config(id,instance_country_id,point_id,enabled,enabled_at,version,updated_by,created_at,updated_at) values(gen_random_uuid(),'" + ic + "','" + point + "'," + enabled
            + ",now(),2,'" + by + "',now(),now());insert into " + s + ".point_draw_config_history(id,instance_country_id,point_id,enabled,reason,post_count,changed_by,created_at,updated_at) values(gen_random_uuid(),'"
            + ic + "','" + point + "'," + enabled + ",'Configuración por punto',2,'" + by + "',now(),now());";
    }
    private static String members(String s, UUID ic, UUID point, UUID... posts) {
        return Arrays.stream(posts).map(p -> "insert into " + s + ".point_draw_post(id,instance_country_id,point_id,post_id,created_at,updated_at) values(gen_random_uuid(),'" + ic + "','" + point + "','" + p + "',now(),now());")
            .collect(Collectors.joining());
    }

    private AssignmentResource resource(UUID company) {
        AssignmentResource r = new AssignmentResource();r.skillProfiles=skillProfiles; r.em = em; r.tenant = tenant; r.mapper = mapper; r.publications = publications;
        r.pointResponsibilities = responsibilities; r.rolePolicy = new AssignmentRolePolicy(); r.overlapGuard = overlapGuard;
        r.scope = new AssignmentScopeService() { @Override public Set<UUID> allowedCompanyIds() { return Set.of(company); } @Override public boolean canEditCompany(UUID id) { return company.equals(id); } };
        r.identity = (SecurityIdentity) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{SecurityIdentity.class}, (proxy, method, args) -> {
            if (method.getName().equals("isAnonymous") || method.getName().equals("hasRole")) return false;
            if (method.getName().equals("getPrincipal")) return (Principal) () -> "coordinador";
            throw new UnsupportedOperationException(method.getName());
        });
        r.operationalScope = new OperationalScopeService() { @Override public void requireCompanyForCompanyRoles(UUID id) {} };
        r.coverageRolePolicy = new IncidentCoverageRolePolicy() { @Override public void requireFutureShiftPermission() {} };
        return r;
    }
}
