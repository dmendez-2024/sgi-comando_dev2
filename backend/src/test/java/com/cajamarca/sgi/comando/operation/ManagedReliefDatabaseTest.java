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
            null, null, null, null, null, null, null, unhandled, null, null, null, null, null);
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

    static List<String> ids(ConsolePage<NonComplianceResource.Row> found) { return found.items().stream().map(NonComplianceResource.Row::id).toList(); }
    static List<String> previous(NonComplianceResource.Row row) { return row.previous().stream().map(p -> p.code() + " " + p.employeeName()).toList(); }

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
            null, null, null, null, null, null, null, null, management, null, null, null, null);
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
            assertEquals(1, found.total(), "un turno, una sola fila: la del agente que lo tiene hoy");
            var mine = found.items().getFirst();
            assertEquals("RELEVO:" + relief + ":" + second, mine.id());
            assertEquals(second, mine.employeeId());
            assertEquals("Asignación tardía", mine.title());
            assertNull(mine.incident(), "el incidente del primero no es suyo");
            assertEquals(List.of("INC-1 Primero"), previous(mine), "lo del primero queda en la misma fila");
            assertFalse(mine.detail().contains("Primero"), "el motivo que pasa al incidente del segundo no nombra al primero");
            assertTrue(mine.openedAt().isBefore(start), "el caso del turno empezó con el primero");
            assertEquals(1, page(null, "true").total(), "la falta del segundo queda por atender");
            for (String search : List.of("INC-1", "Primero", "Segundo")) assertEquals(List.of(mine.id()), ids(page(search, null)), search);
            // Se gestiona también la del segundo: la misma fila, con su incidente, y nada queda por atender.
            incident(mine.id(), second, "INC-2", "FINALIZED");
            for (String search : List.of(code(relief), "INC-1", "INC-2")) assertEquals(List.of(mine.id()), ids(page(search, null)), search);
            assertEquals("INC-2", page(code(relief), null).items().getFirst().incident().code());
            incident(relief, "INC-3", "FINALIZED");
            for (String search : List.of("INC-1", "INC-3")) assertEquals(List.of(mine.id()), ids(page(search, null)), "cualquiera de los incidentes del primero: " + search);
            sql("delete from incident_notification where code='INC-3'");
            assertEquals(0, page(null, "true").total());
            // Y si el turno vuelve a cambiar de manos, sigue la última gestionada y ninguna de las dos se pierde.
            UUID third = UUID.randomUUID();
            sql("update operational_assignment set actual_employee_id=?1,actual_assigned_at=?2 where id=?3", third, now.minus(Duration.ofMinutes(5)), relief);
            var last = page(code(relief), null).items();
            assertEquals(1, last.size());
            assertEquals(second, last.getFirst().employeeId());
            assertEquals("INC-2", last.getFirst().incident().code());
            assertEquals(List.of("INC-1 Primero"), previous(last.getFirst()));
            assertEquals(1, resource().list(null, null).size(), "el listado completo usa la misma regla");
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
            var found = page(code(relief), null);
            assertEquals(List.of("RELEVO:" + relief + ":" + second), ids(found));
            assertEquals("INC-2", found.items().getFirst().incident().code());
            assertTrue(history("noncompliance:" + ids(found).getFirst()).contains("Emitió el incidente INC-2|Por la falta de Segundo."), "la falta es del agente del caso");
        });
    }

    @Inject com.cajamarca.sgi.comando.common.CountryZone zone;

    /** Historial del caso, en una línea por paso. */
    String history(String id) { return history(id, e -> e.state() + "|" + e.actor() + "|" + e.action() + "|" + e.detail()); }
    String history(String id, java.util.function.Function<com.cajamarca.sgi.comando.console.ConsoleCaseResource.Event, String> line) {
        try {
            var cases = new com.cajamarca.sgi.comando.console.ConsoleCaseResource();
            for (var x : java.util.Map.of("em", em, "tenant", resource().tenant, "countryZone", zone).entrySet()) {
                var field = cases.getClass().getDeclaredField(x.getKey());
                field.setAccessible(true);
                field.set(cases, x.getValue());
            }
            return cases.timeline(id).stream().map(line).collect(java.util.stream.Collectors.joining("\n"));
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    @Test
    void elHistorialReuneLoDeTodosLosAgentesDelTurno() {
        isolated(() -> {
            UUID relief = shift(start);
            incident(relief, "INC-1", "FINALIZED");
            reassign(relief, now.minus(Duration.ofMinutes(80)));
            submit(relief, second, now.minus(Duration.ofMinutes(5)));
            incident("RELEVO:" + relief + ":" + second, second, "INC-2", "FINALIZED");
            String all = history("noncompliance:RELEVO:" + relief);
            assertTrue(all.contains("Empezó el turno sin relevo registrado") && all.contains("Quedó asignado") && all.contains("Segundo|Registró el relevo"), all);
            assertTrue(all.contains("Emitió el incidente INC-1|Por la falta de Primero.") && all.contains("Emitió el incidente INC-2|Por la falta de Segundo."), all);
            assertEquals(all.lines().count(), all.lines().distinct().count(), all);
            // La misma historia desde cualquier id con que se abra el caso.
            assertEquals(all, history("noncompliance:RELEVO:" + relief + ":" + second));
            // En Consignas, la ejecución sigue siendo solo de quien la hizo.
            String done = history("execution:REL:" + relief);
            assertTrue(done.contains("Segundo|Registró el relevo") && !done.contains("Empezó el turno"), done);
            // Cada paso dice de quién es la falta: la pantalla resuelve cada una aparte.
            String faults = history("noncompliance:RELEVO:" + relief, e -> e.action() + "|" + e.fault());
            for (String step : List.of("Empezó el turno sin relevo registrado|Primero", "Emitió el incidente INC-1|Primero", "Registró el relevo en la app del Operador|Segundo", "Emitió el incidente INC-2|Segundo"))
                assertTrue(faults.lines().toList().contains(step), step + "\n" + faults);
            UUID single = shift(start.plus(Duration.ofMinutes(1)));
            assertFalse(history("noncompliance:RELEVO:" + single, e -> "" + e.fault()).contains("Primero"), "con un solo agente no hace falta decirlo");
        });
    }

    @Test
    void losTramosDelAnteriorNoSiguenCuandoYaDejoElTurno() {
        isolated(() -> {
            UUID relief = shift(now.minus(Duration.ofMinutes(200)));
            incident(relief, "INC-1", "FINALIZED");
            reassignedBy("ana", relief, now.minus(Duration.ofMinutes(100)));
            String all = history("noncompliance:RELEVO:" + relief);
            assertTrue(all.contains("Empezó el turno sin relevo registrado") && !all.contains("2 horas del inicio"), all);
            assertTrue(all.contains("Venció la tolerancia sin relevo registrado"), all);
        });
    }

    @Test
    void conTresAgentesCadaUnoApareceUnaVez() {
        isolated(() -> {
            UUID relief = shift(now.minus(Duration.ofMinutes(300))), third = UUID.randomUUID();
            sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name) values (?1,?2,'Tercero')", third, tenant);
            incident(relief, "INC-1", "FINALIZED");
            reassignedBy("ana", relief, now.minus(Duration.ofMinutes(200)));
            incident("RELEVO:" + relief + ":" + second, second, "INC-2", "FINALIZED");
            Instant at = now.minus(Duration.ofMinutes(100));
            sql("update operational_assignment set actual_employee_id=?1,actual_assigned_at=?2 where id=?3", third, at, relief);
            sql("insert into assignment_event(id,instance_country_id,assignment_plan_id,assignment_id,shift_occurrence_id,event_type,original_employee_id,new_employee_id,actor_username,occurred_at)"
                + " select ?1,a.instance_country_id,a.assignment_plan_id,a.id,a.shift_occurrence_id,'REASSIGNMENT_CREATED',?2,?3,'ana',?4 from operational_assignment a where a.id=?5",
                UUID.randomUUID(), second, third, at.plusMillis(1), relief);
            var rows = page(code(relief), null).items();
            assertEquals(1, rows.size());
            assertEquals(third, rows.getFirst().employeeId());
            assertEquals(List.of("INC-1 Primero", "INC-2 Segundo"), previous(rows.getFirst()));
            assertEquals(1, page(null, "true").total());
            String all = history("noncompliance:" + rows.getFirst().id());
            for (String once : List.of("Se abrió el relevo del turno", "Empezó el turno sin relevo registrado", "Asignó a Segundo", "Asignó a Tercero", "INC-1", "INC-2"))
                assertEquals(1, all.lines().filter(x -> x.contains(once)).count(), once + "\n" + all);
            assertEquals(2, all.lines().filter(x -> x.contains("Venció la tolerancia")).count(), all);
        });
    }

    void reassigned(UUID relief, UUID from, UUID to, Instant at) {
        sql("update operational_assignment set actual_employee_id=?1,actual_assigned_at=?2,actual_assigned_by_username='ana' where id=?3", to, at, relief);
        sql("insert into assignment_event(id,instance_country_id,assignment_plan_id,assignment_id,shift_occurrence_id,event_type,original_employee_id,new_employee_id,actor_username,occurred_at)"
            + " select ?1,a.instance_country_id,a.assignment_plan_id,a.id,a.shift_occurrence_id,'REASSIGNMENT_CREATED',?2,?3,'ana',?4 from operational_assignment a where a.id=?5",
            UUID.randomUUID(), from, to, at.plusMillis(1), relief);
    }

    @Test
    void elEnvioDeUnAgenteIntermedioSinIncidenteNoSePierde() {
        isolated(() -> {
            UUID relief = shift(now.minus(Duration.ofMinutes(300))), third = UUID.randomUUID();
            sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name) values (?1,?2,'Tercero')", third, tenant);
            incident(relief, "INC-1", "FINALIZED");
            reassigned(relief, first, second, now.minus(Duration.ofMinutes(250)));
            submit(relief, second, now.minus(Duration.ofMinutes(230)));
            reassigned(relief, second, third, now.minus(Duration.ofMinutes(100)));
            String all = history("noncompliance:RELEVO:" + relief + ":" + third);
            assertEquals(1, all.lines().filter(x -> x.contains("Segundo|Registró el relevo")).count(), all);
            assertTrue(all.contains("Cambio de agente|ana|Asignó a Segundo|") && all.contains("ana|Asignó a Tercero a las "), all);
        });
    }

    @Test
    void siElPrimeroVuelveYSeVaDeNuevoSeVenSusDosEtapas() {
        isolated(() -> {
            Instant begins = now.minus(Duration.ofMinutes(400));
            UUID relief = shift(begins);
            incident(relief, "INC-1", "FINALIZED");
            reassigned(relief, first, second, begins.plus(Duration.ofMinutes(30)));
            reassigned(relief, second, first, begins.plus(Duration.ofMinutes(60)));
            reassigned(relief, first, second, begins.plus(Duration.ofMinutes(200)));
            String all = history("noncompliance:RELEVO:" + relief);
            for (String step : List.of("Se abrió el relevo del turno", "Empezó el turno sin relevo registrado", "Asignó a Primero a las "))
                assertEquals(1, all.lines().filter(x -> x.contains(step)).count(), step + "\n" + all);
            assertEquals(2, all.lines().filter(x -> x.contains("Venció la tolerancia")).count(), all);
        });
    }

    @Test
    void laFilaDelReemplazoYaGestionadoCuentaDesdeQueLlego() {
        isolated(() -> {
            Instant begins = now.minus(Duration.ofMinutes(300));
            UUID relief = shift(begins), third = UUID.randomUUID();
            incident(relief, "INC-1", "FINALIZED");
            reassigned(relief, first, second, begins.plus(Duration.ofMinutes(30)));
            incident("RELEVO:" + relief + ":" + second, second, "INC-2", "FINALIZED");
            reassigned(relief, second, third, now.minus(Duration.ofMinutes(5)));
            var row = page(code(relief), null).items().getFirst();
            assertEquals(second, row.employeeId());
            assertEquals(begins.plus(Duration.ofMinutes(90)), row.changedAt().truncatedTo(ChronoUnit.SECONDS), "venció su tolerancia, 60 minutos después de llegar");
            assertEquals(begins.minus(Duration.ofMinutes(59)), row.openedAt(), "el caso del turno empezó con el primero");
        });
    }

    /** Filas de Ejecuciones de ese relevo (el envío registrado). */
    long executions(UUID relief) {
        var x = new ConsoleExecutionResource();
        x.em = em; x.tenant = resource().tenant; x.scope = resource().scope;
        return x.page(now.minus(Duration.ofDays(1)).toString(), now.plus(Duration.ofDays(1)).toString(), 0, 20, code(relief),
            null, null, null, null, null, null, null, null, null).total();
    }

    @Test
    void siElReemplazoSiRegistraNoSaleOtraFila() {
        isolated(() -> {
            UUID relief = shift(start), other = shift(start.plus(Duration.ofMinutes(1)));
            reassign(relief, now.minus(Duration.ofMinutes(10)));
            for (UUID x : List.of(relief, other)) {
                submit(x, x == relief ? second : first, now.minus(Duration.ofMinutes(5)));
                sql("insert into relief_event(id,instance_country_id,post_id) select id,instance_country_id,?1 from operator_relief_submission where assignment_id=?2", post, x);
            }
            assertEquals(1, executions(relief), "sin incidente, su envío es su única fila");
            assertEquals(0, page(code(relief), null).total());
            incident(relief, "INC-1", "FINALIZED");
            assertEquals(0, executions(relief), "ya gestionado: el envío va en el Historial del caso");
            managedByFirst(relief, page(code(relief), null));
            assertTrue(history("noncompliance:RELEVO:" + relief).contains("Segundo|Registró el relevo"));
            incident(other, "INC-2", "FINALIZED");
            assertEquals(1, executions(other), "con un solo agente no cambia, aunque tenga su incidente");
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
            String two = history("execution:REL:" + relief);
            assertTrue(two.startsWith("Tardío|Ana Coordinadora|Asignó a Segundo a las "), two);
            String all = history("noncompliance:RELEVO:" + relief);
            assertTrue(all.startsWith("Pendiente|SGI|Se abrió el relevo del turno|") && all.contains("Tardío|Ana Coordinadora|Asignó a Segundo a las "), all);
            assertFalse(all.contains("Cambio de agente"), all);
            assertTrue(two.contains("minutos de tolerancia para registrar el relevo · Antes el turno estaba asignado a Primero.") && !two.contains("Cambio de agente"), two);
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
