package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Consola · Relevo: el caso con un incidente emitido sigue en la lista aunque después el turno pase a otro agente. */
@QuarkusTest
class ManagedReliefDatabaseTest {
    @Inject EntityManager em;
    final UUID tenant = UUID.randomUUID(), company = UUID.randomUUID(), point = UUID.randomUUID(), post = UUID.randomUUID(), plan = UUID.randomUUID();
    final UUID first = UUID.randomUUID(), second = UUID.randomUUID();
    final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS), start = now.minus(Duration.ofMinutes(100));

    void sql(String sql, Object... args) {
        var q = em.createNativeQuery(sql);
        for (int i = 0; i < args.length; i++) q.setParameter(i + 1, args[i]);
        q.executeUpdate();
    }

    UUID shift(Instant startsAt) {
        UUID shift = UUID.randomUUID(), assignment = UUID.randomUUID();
        sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at) values (?1,?2,?3,?4,?5)", shift, tenant, post, startsAt, startsAt.plus(Duration.ofHours(12)));
        sql("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,actual_employee_id,status,actual_assigned_at) values (?1,?2,?3,?4,?5,'PUBLISHED',?6)",
            assignment, tenant, plan, shift, first, startsAt.minus(Duration.ofDays(1)));
        return assignment;
    }

    void reassign(UUID assignment, Instant at) {
        sql("update operational_assignment set actual_employee_id=?1,status='REASSIGNED',actual_assigned_at=?2 where id=?3", second, at, assignment);
    }

    void submit(UUID assignment, UUID employee, Instant at) {
        sql("insert into operator_relief_submission(id,instance_country_id,assignment_id,employee_id,received_at) values (?1,?2,?3,?4,?5)", UUID.randomUUID(), tenant, assignment, employee, at);
    }

    void incident(UUID assignment, String code, String status) { incident("RELEVO:" + assignment, first, code, status); }

    void incident(String nonCompliance, UUID agent, String code, String status) {
        sql("insert into incident_notification(id,instance_country_id,code,status,company_id,created_by,payload_json,created_at,updated_at) values (?1,?2,?3,?4,?5,'monitor',?6,?7,?7)",
            UUID.randomUUID(), tenant, code, status, company, "{\"nonComplianceId\":\"" + nonCompliance + "\",\"collaboratorIds\":[\"" + agent + "\"],\"sanction\":false}", now);
    }

    NonComplianceResource resource() {
        var resource = new NonComplianceResource();
        resource.em = em;
        resource.tenant = new TenantContext() { @Override public UUID instanceCountryId() { return tenant; } };
        resource.scope = new OperationalScopeService() {
            @Override public Set<UUID> allowedCompanyIdsForCompanyRoles() { return Set.of(company); }
            @Override public String username() { return "monitor"; }
        };
        return resource;
    }

    ConsolePage<NonComplianceResource.Row> page(String query, String unhandled) {
        return resource().page(now.minus(Duration.ofDays(1)).toString(), now.plus(Duration.ofDays(1)).toString(), 0, 20, query,
            null, null, null, null, null, null, null, unhandled, null, null, null, null);
    }

    static String code(UUID assignment) { return "REV-" + assignment.toString().substring(0, 8).toUpperCase(Locale.ROOT); }

    void isolated(Runnable body) {
        QuarkusTransaction.begin();
        try {
            em.unwrap(org.hibernate.Session.class).doWork(c -> c.unwrap(org.postgresql.PGConnection.class).setPrepareThreshold(0));
            // Tablas temporales que tapan a las reales: la prueba no escribe en la base compartida.
            for (String table : List.of("company", "point", "post", "employee_operational_snapshot", "assignment_plan", "shift_occurrence",
                    "operational_assignment", "operator_relief_submission", "relief_event", "incident_notification",
                    "consignment", "consignment_compliance", "patrol_definition", "operator_shift_patrol_omission", "sanction", "operator_relief_start", "console_case_message", "assignment_event", "assignment_publication"))
                sql("create temp table " + table + " on commit drop as select * from public." + table + " with no data");
            sql("insert into company(id,instance_country_id,name,code) values (?1,?2,'Compañía','CMP')", company, tenant);
            sql("insert into point(id,instance_country_id,company_id,name,client_name) values (?1,?2,?3,'Punto','Cliente')", point, tenant, company);
            sql("insert into post(id,instance_country_id,point_id,name,code) values (?1,?2,?3,'Puesto','P1')", post, tenant, point);
            sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name) values (?1,?3,'Primero'),(?2,?3,'Segundo')", first, second, tenant);
            sql("insert into assignment_plan(id,instance_country_id,company_id,status) values (?1,?2,?3,'PUBLISHED')", plan, tenant, company);
            body.run();
        } finally {
            QuarkusTransaction.rollback();
        }
    }

    void managedByFirst(UUID assignment, ConsolePage<NonComplianceResource.Row> found) {
        assertEquals(1, found.total());
        var row = found.items().getFirst();
        assertEquals("RELEVO:" + assignment, row.id());
        assertEquals(first, row.employeeId(), "la falta es del agente notificado, no del nuevo");
        assertEquals("Primero", row.employeeName());
        assertEquals("Relevo no registrado", row.title());
        assertEquals("No se registró el relevo al iniciar el turno. Gestionado con el incidente INC-1; después el turno se asignó a Segundo.", row.detail());
        assertEquals("INC-1", row.incident().code());
        assertNull(row.observationReason());
        assertTrue(row.openedAt().isBefore(start), "el caso empezó con el turno, no con la reasignación");
    }

    @Test
    void elGestionadoSigueVisibleAlReasignarElTurno() {
        isolated(() -> {
            UUID relief = shift(start);
            assertEquals("No se registró el relevo al iniciar el turno.", page(code(relief), null).items().getFirst().detail());
            incident(relief, "INC-1", "FINALIZED");
            reassign(relief, now.minus(Duration.ofMinutes(10)));
            managedByFirst(relief, page(code(relief), null));
            managedByFirst(relief, page("INC-1", null));
            assertEquals(0, page(null, "true").total(), "ya gestionado: no vuelve a Atención requerida");
            assertEquals(1, resource().list(null, null).size(), "el listado completo usa la misma regla");
            // El agente nuevo registra dentro de su tolerancia: el caso del anterior sigue ahí.
            submit(relief, second, now.minus(Duration.ofMinutes(5)));
            managedByFirst(relief, page(code(relief), null));
        });
    }

    ConsolePage<NonComplianceResource.Row> inState(String management) {
        return resource().page(now.minus(Duration.ofDays(1)).toString(), now.plus(Duration.ofDays(1)).toString(), 0, 20, null,
            null, null, null, null, null, null, null, null, management, null, null, null);
    }

    @Test
    void elEstadoDelGestionadoSigueLosTramosDelRelevo() {
        isolated(() -> {
            UUID relief = shift(start);
            incident(relief, "INC-1", "FINALIZED");
            reassign(relief, now.minus(Duration.ofMinutes(10)));
            assertEquals(1, inState("Tardío").total(), "antes de T+120");
            sql("update shift_occurrence set starts_at=?1 where instance_country_id=?2", now.minus(Duration.ofMinutes(130)), tenant);
            assertEquals("Relevo no realizado", page(null, null).items().getFirst().title());
            assertEquals(1, inState("No efectuado").total());
            assertEquals(0, inState("Tardío").total());
        });
    }

    @Test
    void siElNotificadoSiLlegoATiempoNoSeDiceQueFalto() {
        isolated(() -> {
            UUID relief = shift(start);
            incident(relief, "INC-1", "FINALIZED");
            submit(relief, first, start.minus(Duration.ofMinutes(15)));
            var row = page("INC-1", null).items().getFirst();
            assertEquals("Relevo registrado a tiempo", row.title());
            assertTrue(row.detail().matches("Registró el relevo a las \\d\\d:\\d\\d, a tiempo\\. Tiene emitido el incidente INC-1\\."), row.detail());
            assertEquals(1, inState("Efectuado").total());
        });
    }

    @Test
    void sinIncidenteEmitidoRigeLaToleranciaDeSiempre() {
        isolated(() -> {
            UUID relief = shift(start);
            reassign(relief, now.minus(Duration.ofMinutes(10)));
            assertEquals(0, page(code(relief), null).total(), "sin incidente");
            incident(relief, "INC-1", "DRAFT");
            assertEquals(0, page(code(relief), null).total(), "el borrador tiene su propia fila en Novedades");
        });
    }

    @Test
    void siElAgenteNuevoTampocoRegistraLaFaltaEsSuya() {
        isolated(() -> {
            UUID relief = shift(start);
            incident(relief, "INC-1", "FINALIZED");
            reassign(relief, now.minus(Duration.ofMinutes(70)));
            var found = page(code(relief), null);
            assertEquals(2, found.total(), "cada agente, su caso");
            var mine = found.items().getFirst();
            assertEquals("RELEVO:" + relief + ":" + second, mine.id());
            assertEquals(second, mine.employeeId());
            assertEquals("Asignación tardía", mine.title());
            assertNull(mine.incident(), "el incidente del primero no es suyo");
            assertEquals(1, page(null, "true").total(), "la falta del segundo queda por atender");
            managedByFirst(relief, page("INC-1", null));
            // Se gestiona también la del segundo: cada caso con su incidente, sin filas repetidas.
            incident(mine.id(), second, "INC-2", "FINALIZED");
            assertEquals(2, page(code(relief), null).total());
            assertEquals(second, page("INC-2", null).items().getFirst().employeeId());
            assertEquals(0, page(null, "true").total());
            // Y si el turno vuelve a cambiar de manos, ninguno de los dos se pierde.
            UUID third = UUID.randomUUID();
            sql("update operational_assignment set actual_employee_id=?1,actual_assigned_at=?2 where id=?3", third, now.minus(Duration.ofMinutes(5)), relief);
            assertEquals(Set.of(first, second), page(code(relief), null).items().stream().map(NonComplianceResource.Row::employeeId).collect(java.util.stream.Collectors.toSet()));
        });
    }

    @Test
    void elGestionadoQueSiRegistroTardeLoDiceAunqueCambieElTurno() {
        isolated(() -> {
            UUID relief = shift(start);
            submit(relief, first, start.plus(Duration.ofMinutes(20)));
            incident(relief, "INC-1", "FINALIZED");
            reassign(relief, now.minus(Duration.ofMinutes(10)));
            var row = page("INC-1", null).items().getFirst();
            assertEquals("Relevo registrado tarde", row.title());
            assertEquals(first, row.employeeId());
            assertTrue(row.detail().contains("después de la hora límite. Gestionado con el incidente INC-1; después el turno se asignó a Segundo."), row.detail());
            assertEquals(1, inState("Efectuado (con obs)").total());
            assertNotNull(row.observationReason());
        });
    }

    @Test
    void elSegundoCasoNoSeRepiteSiSuIncidenteNombraAOtro() {
        isolated(() -> {
            UUID relief = shift(start);
            incident(relief, "INC-1", "FINALIZED");
            reassign(relief, now.minus(Duration.ofMinutes(70)));
            incident("RELEVO:" + relief + ":" + second, first, "INC-2", "FINALIZED");
            var ids = page(code(relief), null).items().stream().map(NonComplianceResource.Row::id).toList();
            assertEquals(2, ids.size());
            assertEquals(2, Set.copyOf(ids).size());
        });
    }

    @Inject com.cajamarca.sgi.comando.common.CountryZone zone;

    /** Historial del caso, en una línea por paso. */
    String history(String id) {
        try {
            var cases = new com.cajamarca.sgi.comando.console.ConsoleCaseResource();
            for (var x : java.util.Map.of("em", em, "tenant", resource().tenant, "countryZone", zone).entrySet()) {
                var field = cases.getClass().getDeclaredField(x.getKey());
                field.setAccessible(true);
                field.set(cases, x.getValue());
            }
            return cases.timeline(id).stream().map(e -> e.state() + "|" + e.actor() + "|" + e.action() + "|" + e.detail()).collect(java.util.stream.Collectors.joining("\n"));
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    @Test
    void cadaCasoTieneElHistorialDeSuAgente() {
        isolated(() -> {
            UUID relief = shift(start);
            incident(relief, "INC-1", "FINALIZED");
            reassign(relief, now.minus(Duration.ofMinutes(80)));
            submit(relief, second, now.minus(Duration.ofMinutes(5)));
            incident("RELEVO:" + relief + ":" + second, second, "INC-2", "FINALIZED");
            String one = history("noncompliance:RELEVO:" + relief), two = history("noncompliance:RELEVO:" + relief + ":" + second);
            assertTrue(one.contains("Empezó el turno sin relevo registrado") && one.contains("INC-1"), one);
            assertFalse(one.contains("Quedó asignado") || one.contains("Registró el relevo") || one.contains("INC-2"), one);
            assertTrue(two.contains("Quedó asignado") && two.contains("Segundo|Registró el relevo") && two.contains("INC-2"), two);
            assertFalse(two.contains("INC-1"), two);
            String done = history("execution:REL:" + relief);
            assertTrue(done.contains("Segundo|Registró el relevo") && done.contains("INC-2") && !done.contains("INC-1"), done);
        });
    }

    /** Lo que deja Asignaciones al cambiar de agente: el turno con quien lo asignó y su registro. */
    void reassignedBy(String username, UUID assignment, Instant at) {
        reassign(assignment, at);
        sql("update operational_assignment set actual_assigned_by_username=?1 where id=?2", username, assignment);
        sql("insert into assignment_event(id,instance_country_id,assignment_plan_id,assignment_id,shift_occurrence_id,event_type,original_employee_id,new_employee_id,actor_username,occurred_at)"
            + " select ?1,a.instance_country_id,a.assignment_plan_id,a.id,a.shift_occurrence_id,'REASSIGNMENT_CREATED',?2,?3,?4,?5 from operational_assignment a where a.id=?6",
            UUID.randomUUID(), first, second, username, at.plusMillis(1), assignment);
    }

    @Test
    void elHistorialDiceQuienAsignoYQuienTeniaElTurno() {
        isolated(() -> {
            sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name,corporate_email) values (?1,?2,'Ana Coordinadora','ana@empresa.ec')", UUID.randomUUID(), tenant);
            // Con el turno en curso: el tramo «Tardío» es de quien asignó y no se repite como «Cambio de agente».
            UUID relief = shift(start);
            incident(relief, "INC-1", "FINALIZED");
            reassignedBy("ANA@empresa.ec", relief, now.minus(Duration.ofMinutes(80)));
            submit(relief, second, now.minus(Duration.ofMinutes(50)));
            String two = history("execution:REL:" + relief), one = history("noncompliance:RELEVO:" + relief);
            assertTrue(two.startsWith("Tardío|Ana Coordinadora|Asignó a Segundo a las "), two);
            assertTrue(two.contains("minutos de tolerancia para registrar el relevo · Antes el turno estaba asignado a Primero.") && !two.contains("Cambio de agente"), two);
            assertTrue(one.contains("Cambio de agente|Ana Coordinadora|Asignó a Segundo|Antes el turno estaba asignado a Primero."), one);
            // Cambiado con anticipación: los tramos siguen siendo del sistema y el cambio va en su propio paso.
            UUID early = shift(start.plus(Duration.ofMinutes(1)));
            reassignedBy("SISTEMA:X", early, start.minus(Duration.ofHours(5)));
            assertTrue(history("noncompliance:RELEVO:" + early).startsWith("Cambio de agente|SGI|Asignó a Segundo|Antes el turno estaba asignado a Primero.\nPendiente|SGI|Se abrió el relevo del turno|"), history("noncompliance:RELEVO:" + early));
        });
    }

    @Test
    void elRelevoEnviadoAntesDelCambioSigueANombreDeQuienLoEnvio() {
        isolated(() -> {
            UUID relief = shift(start);
            submit(relief, first, now.minus(Duration.ofMinutes(60)));
            reassignedBy("ana", relief, now.minus(Duration.ofMinutes(20)));
            String history = history("execution:REL:" + relief);
            assertTrue(history.contains("|Primero|Registró el relevo") && !history.contains("|Segundo|"), history);
            assertTrue(history.endsWith("Cambio de agente|ana|Asignó a Segundo|Antes el turno estaba asignado a Primero."), history);
        });
    }

    @Test
    void elCambioHechoEnUnaRevisionDiceQuienLoHizoYQuienLoPublico() {
        isolated(() -> {
            UUID relief = shift(start);
            Instant edited = start.minus(Duration.ofHours(6));
            reassign(relief, edited);
            sql("update operational_assignment set actual_assigned_by_username='ana' where id=?1", relief);
            sql("insert into assignment_event(id,instance_country_id,assignment_plan_id,shift_occurrence_id,event_type,original_employee_id,new_employee_id,actor_username,payload_json,occurred_at)"
                + " select ?1,a.instance_country_id,a.assignment_plan_id,a.shift_occurrence_id,'ASSIGNMENT_REVISION_APPLIED',?2,?3,'ana',?4,?5 from operational_assignment a where a.id=?6",
                UUID.randomUUID(), first, second, "{\"publishedBy\":\"luis\",\"modifiedAt\":\"" + edited + "\"}", start.minus(Duration.ofHours(4)), relief);
            String history = history("execution:PRE:" + relief);
            assertTrue(history.startsWith("Cambio de agente|ana|Asignó a Segundo|Antes el turno estaba asignado a Primero · Cambio publicado por luis.\nPendiente|SGI|"), history);
        });
    }

    @Test
    void siLaProgramacionSePublicaConElTurnoEnCursoLoDiceQuienLaPublico() {
        isolated(() -> {
            UUID relief = shift(start);
            sql("update operational_assignment set actual_assigned_by_username='ana' where id=?1", relief);
            sql("insert into assignment_publication(id,instance_country_id,assignment_plan_id,version,published_at,published_by) values (?1,?3,?4,1,?5,'luis'),(?2,?3,?4,2,?6,'eva')",
                UUID.randomUUID(), UUID.randomUUID(), tenant, plan, start.plus(Duration.ofMinutes(10)), start.plus(Duration.ofMinutes(30)));
            String history = history("execution:PRE:" + relief);
            assertTrue(history.startsWith("Tardío|luis|Publicó la programación que asigna a Primero a las "), history);
        });
    }

    @Test
    void siElIncidenteNombraAOtroSinCambioDeTurnoSigueSiendoUnSoloCaso() {
        isolated(() -> {
            UUID relief = shift(start);
            incident("RELEVO:" + relief, second, "INC-1", "FINALIZED");
            var found = page(code(relief), null);
            assertEquals(1, found.total());
            assertEquals(first, found.items().getFirst().employeeId());
        });
    }

    @Test
    void laPatrullaYLaConsignaGestionadasSiguenANombreDeQuienFallo() {
        isolated(() -> {
            UUID relief = shift(start), omission = UUID.randomUUID(), compliance = UUID.randomUUID(), definition = UUID.randomUUID(), consignment = UUID.randomUUID();
            submit(relief, first, start.minus(Duration.ofMinutes(15)));
            sql("insert into patrol_definition(id,instance_country_id,name) values (?1,?2,'Ronda')", definition, tenant);
            sql("insert into consignment(id,instance_country_id,code,title) values (?1,?2,'C1','Revisar puerta')", consignment, tenant);
            sql("insert into operator_shift_patrol_omission(id,instance_country_id,assignment_id,employee_id,patrol_definition_id,window_start,window_end) values (?1,?2,?3,?4,?5,?6,?7)",
                omission, tenant, relief, first, definition, start, start.plus(Duration.ofMinutes(30)));
            sql("insert into consignment_compliance(id,instance_country_id,assignment_id,employee_id,consignment_id,result,occurred_at,created_at) values (?1,?2,?3,?4,?5,'NO_CUMPLIDA',?6,?6)",
                compliance, tenant, relief, first, consignment, start.plus(Duration.ofMinutes(20)));
            assertEquals(2, page(null, null).total());
            // Reasignado en la última hora del turno: sin incidente se ocultan, como siempre.
            sql("update shift_occurrence set ends_at=?1 where instance_country_id=?2", now.plus(Duration.ofMinutes(20)), tenant);
            reassign(relief, now.minus(Duration.ofMinutes(10)));
            assertEquals(0, page(null, null).total());
            incident("PATRULLA:" + omission, first, "INC-1", "FINALIZED");
            incident("CONSIGNA:" + compliance, first, "INC-2", "FINALIZED");
            assertTrue(history("noncompliance:CONSIGNA:" + compliance).startsWith("No efectuado|Primero|Registró la consigna C1 «Revisar puerta» como no cumplida"), "la reportó el agente");
            sql("update consignment_compliance set payload_json='{\"source\":\"SHIFT_SYNC_COMPLETION\"}' where id=?1", compliance);
            assertTrue(history("noncompliance:CONSIGNA:" + compliance).startsWith("No efectuado|SGI|Registró la consigna C1"), "la cerró el sistema al conciliar el turno");
            for (String code : List.of("INC-1", "INC-2")) {
                var found = page(code, null);
                assertEquals(1, found.total(), code);
                assertEquals("Primero", found.items().getFirst().employeeName());
                assertEquals(first, found.items().getFirst().employeeId());
            }
        });
    }

    @Test
    void elRelevoRegistradoATiempoNoEsCaso() {
        isolated(() -> {
            UUID relief = shift(start);
            submit(relief, first, start.minus(Duration.ofMinutes(15)));
            assertEquals(0, page(code(relief), null).total());
        });
    }
}
