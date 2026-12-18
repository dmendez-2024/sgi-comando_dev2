package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import io.quarkus.arc.ClientProxy;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M01-4, M05-2 y M05-3 del documento «DEV 2 · Motor de utilización» contra PostgreSQL de pruebas: empleado efectivo en
 * el adaptador, un resultado por corte e idempotencia, y fallo sin resultado parcial con reintento. Datos sintéticos;
 * los cortes usan una fecha lejana al azar y se borran al terminar.
 */
@QuarkusTest
class UtilizationCutStoreTest {
    @Inject TenantContext tenant;
    @Inject UtilizationCutStore store;
    @Inject UtilizationDataService data;

    static LocalDate farDate() { return LocalDate.of(2200, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(0, 100_000)); }

    private Company company() {
        Company c = new Company(); c.instanceCountryId = tenant.instanceCountryId(); c.code = "UC-" + UUID.randomUUID().toString().substring(0, 10);
        c.name = c.code; c.status = "ACTIVE"; c.sourceSystem = "TEST"; c.companyType = "SECURITY"; c.versionNumber = 1; c.persist();
        return c;
    }
    private EmployeeOperationalSnapshot employee(Company c, String name) {
        EmployeeOperationalSnapshot e = new EmployeeOperationalSnapshot(); e.instanceCountryId = tenant.instanceCountryId(); e.employeeId = UUID.randomUUID();
        e.companyId = c.id; e.fullName = name; e.roleCode = "MONITOR"; e.employmentStatus = "ACTIVE"; e.updatedFromSourceAt = Instant.now(); e.persist();
        return e;
    }

    @Test @TestTransaction void m01_4_elTurnoReasignadoCuentaParaElEmpleadoEfectivoUnaSolaVez() {
        LocalDate start = LocalDate.of(2098, 3, 4);
        ZoneId zone = UtilizationDataService.ZONE;
        Company c = company();
        EmployeeOperationalSnapshot a = employee(c, "A"), b = employee(c, "B");
        CoordinationPost post = new CoordinationPost(); post.instanceCountryId = tenant.instanceCountryId(); post.companyId = c.id;
        post.code = "UC-" + UUID.randomUUID().toString().substring(0, 10); post.name = "Monitoreo"; post.postType = "MONITORING"; post.format = "24/7";
        post.rotation = "6-2"; post.shiftStartTime = LocalTime.of(7, 0); post.dayMask = 127; post.status = "ACTIVE"; post.configurationLocked = true;
        post.updatedByUsername = "fixture"; post.persist();
        AssignmentPlanEntity plan = new AssignmentPlanEntity(); plan.instanceCountryId = tenant.instanceCountryId(); plan.companyId = c.id;
        plan.weekStart = start.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); plan.status = "PUBLISHED"; plan.publishedSnapshotJson = "{\"fixture\":true}"; plan.persist();
        ShiftOccurrenceEntity s = new ShiftOccurrenceEntity(); s.instanceCountryId = tenant.instanceCountryId(); s.coordinationPostId = post.id; s.localDate = start;
        s.startsAt = start.atTime(7, 0).atZone(zone).toInstant(); s.endsAt = s.startsAt.plusSeconds(12 * 3600); s.shiftCode = "T1"; s.shiftName = "T1"; s.required = true; s.persist();
        // Fila histórica retirada del mismo turno (la base admite una sola asignación activa por turno).
        assignment(plan, s, b.employeeId, null, "REMOVED");
        assignment(plan, s, a.employeeId, b.employeeId, "REASSIGNED");

        UtilizationDataService.Result r = data.calculate(tenant.instanceCountryId(), Set.of(c.id), List.of(a, b), start);
        assertEquals(0, r.agents().get(a.employeeId).p56().scheduled(), 1e-9, "A no recibe el turno reasignado");
        assertTrue(r.agents().get(a.employeeId).unassigned());
        assertEquals(12, r.agents().get(b.employeeId).p56().scheduled(), 1e-9);
        assertEquals(1, r.shifts().get(b.employeeId).size());
        assertTrue(r.errors().isEmpty());
    }
    private void assignment(AssignmentPlanEntity plan, ShiftOccurrenceEntity s, UUID employee, UUID actual, String status) {
        OperationalAssignmentEntity x = new OperationalAssignmentEntity(); x.instanceCountryId = tenant.instanceCountryId(); x.assignmentPlanId = plan.id;
        x.shiftOccurrenceId = s.id; x.employeeId = employee; x.actualEmployeeId = actual; x.status = status; x.warningJson = "[]";
        x.assignedByUsername = "fixture"; x.assignedAt = Instant.now(); x.persist();
    }

    @Test void m05_2_unResultadoPorCorteSinDuplicadosNiMezcla() {
        LocalDate d = farDate();
        Instant now = Instant.now();
        try {
            UUID first = store.claim(d, "02:00", now);
            assertNotNull(first);
            assertNull(store.claim(d, "02:00", now), "El mismo corte en curso no se toma dos veces");
            UtilizationCutStore.CutSummary s1 = store.computeAndSave(first, now);
            assertNull(store.claim(d, "02:00", now.plusSeconds(3600)), "Un corte OK no se repite");
            UUID second = store.claim(d, "14:00", now);
            assertNotNull(second); assertNotEquals(first, second);
            UtilizationCutStore.CutSummary s2 = store.computeAndSave(second, now);
            QuarkusTransaction.requiringNew().run(() -> {
                assertEquals(2, UtilizationCutEntity.count("instanceCountryId=?1 and cutDate=?2", tenant.instanceCountryId(), d));
                assertEquals(1, UtilizationCutEntity.count("instanceCountryId=?1 and cutDate=?2 and slot='02:00'", tenant.instanceCountryId(), d));
                assertEquals(s1.processed(), UtilizationCutAgentEntity.count("cutId", first));
                assertEquals(s2.processed(), UtilizationCutAgentEntity.count("cutId", second));
                assertEquals(UtilizationCutStore.OK, UtilizationCutEntity.<UtilizationCutEntity>findById(first).status);
            });
            assertTrue(s1.computable() <= s1.processed());
            assertEquals(s1.processed() + s1.failed(), s1.byStatus().values().stream().mapToInt(Integer::intValue).sum());
        } finally { cleanup(d); }
    }

    @Test void m05_3_unFalloNoDejaResultadoParcialYElReintentoNoDuplica() {
        LocalDate d = farDate();
        Instant now = Instant.now();
        QuarkusTransaction.requiringNew().run(() -> { Company c = company(); employee(c, "Uno"); employee(c, "Dos"); });
        UtilizationCutStore real = ClientProxy.unwrap(store);
        UtilizationDataService original = real.data;
        try {
            UUID id = store.claim(d, "02:00", now);
            assertNotNull(id);
            // Falla a mitad de guardar los resultados por colaborador.
            real.data = new UtilizationDataService() {
                @Override public Result calculate(UUID tenantId, Set<UUID> companyIds, List<EmployeeOperationalSnapshot> employees, LocalDate start) {
                    Result ok = original.calculate(tenantId, companyIds, employees, start);
                    Map<UUID,ShiftUtilization.AgentResult> failing = new HashMap<>(ok.agents()) {
                        int reads;
                        @Override public ShiftUtilization.AgentResult get(Object key) {
                            if (++reads > 1) throw new IllegalStateException("fallo simulado");
                            return super.get(key);
                        }
                    };
                    return new Result(ok.start(), ok.end(), failing, ok.shifts(), ok.errors());
                }
            };
            assertThrows(IllegalStateException.class, () -> store.computeAndSave(id, now));
            store.fail(id, "IllegalStateException: fallo simulado", now);
            QuarkusTransaction.requiringNew().run(() -> {
                assertEquals(0, UtilizationCutAgentEntity.count("cutId", id), "No queda un corte a medias");
                assertEquals(UtilizationCutStore.FAILED, UtilizationCutEntity.<UtilizationCutEntity>findById(id).status);
            });

            real.data = original;
            assertEquals(id, store.claim(d, "02:00", now.plusSeconds(900)), "El reintento retoma el mismo corte");
            UtilizationCutStore.CutSummary s = store.computeAndSave(id, now.plusSeconds(900));
            assertNull(store.claim(d, "02:00", now.plusSeconds(1800)));
            QuarkusTransaction.requiringNew().run(() -> {
                assertEquals(s.processed(), UtilizationCutAgentEntity.count("cutId", id), "Un resultado por colaborador, sin duplicados");
                UtilizationCutEntity cut = UtilizationCutEntity.findById(id);
                assertEquals(UtilizationCutStore.OK, cut.status);
                assertEquals(2, cut.attempts);
            });
        } finally {
            real.data = original;
            cleanup(d);
        }
    }

    private void cleanup(LocalDate d) {
        QuarkusTransaction.requiringNew().run(() -> UtilizationCutEntity.delete("instanceCountryId=?1 and cutDate=?2", tenant.instanceCountryId(), d));
    }
}
