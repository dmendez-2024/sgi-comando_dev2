package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.runtime.TransactionConfiguration;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Cortes del motor de utilización (DEV-04): tomar un corte sin duplicarlo, calcularlo y guardarlo en una sola
 * transacción (todo o nada), marcar fallos, limpiar cortes viejos y leer el último corte válido.
 */
@ApplicationScoped
public class UtilizationCutStore {
    public static final String RUNNING = "RUNNING", OK = "OK", FAILED = "FAILED";
    /** Intentos por corte (el primero y dos reintentos de la tarea de recuperación). */
    public static final int MAX_ATTEMPTS = 3;
    /**
     * Un corte RUNNING más viejo que esto se considera interrumpido (reinicio o caída del servidor). Es el doble del
     * tiempo máximo de la transacción del cálculo (15 min), así que un corte en curso nunca se toma dos veces.
     */
    public static final Duration STALE_RUNNING = Duration.ofMinutes(30);
    /**
     * Días de cortes que se conservan (el último OK se conserva siempre). Cada corte guarda un resultado por colaborador
     * con sus turnos (decenas de MB con la nómina completa): 7 días bastan para revisar y dar evidencia.
     */
    public static final int RETENTION_DAYS = 7;

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @Inject UtilizationDataService data;

    /** Lo que se guarda por colaborador: su resultado y sus turnos del período (para el detalle de Subutilización). */
    public record AgentSnapshot(ShiftUtilization.AgentResult result, List<UtilizationDataService.ShiftRow> shifts) {}
    /**
     * Último corte OK que muestran las pantallas. lastFailed*: el intento más reciente, si falló después de ese corte
     * (la pantalla avisa que se muestra el anterior).
     */
    public record CutInfo(UUID id, LocalDate cutDate, String slot, LocalDate periodStart, LocalDate periodEnd, Instant calculatedAt,
                          int processed, int failed, LocalDate lastFailedDate, String lastFailedSlot, Instant lastFailedAt) {}

    /**
     * Toma el corte (fecha, franja) para calcularlo. Devuelve su id, o null si ya está hecho, lo está calculando otro
     * proceso o agotó sus intentos. Dos servidores no pueden tomar el mismo corte: lo impide el índice único
     * (instancia, fecha, franja) y la actualización condicionada al estado leído.
     */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public UUID claim(LocalDate cutDate, String slot, Instant now) {
        UUID tenantId = tenant.instanceCountryId();
        UtilizationCutEntity c = UtilizationCutEntity.<UtilizationCutEntity>find("instanceCountryId=?1 and cutDate=?2 and slot=?3", tenantId, cutDate, slot).firstResult();
        if (c == null) {
            c = new UtilizationCutEntity();
            c.instanceCountryId = tenantId; c.cutDate = cutDate; c.slot = slot;
            c.periodStart = cutDate; c.periodEnd = cutDate.plusDays(ShiftUtilization.DAYS - 1);
            c.status = RUNNING; c.attempts = 1; c.startedAt = now;
            c.persist();
            em.flush(); // si otro servidor lo insertó primero, el índice único lo rechaza aquí
            return c.id;
        }
        if (RUNNING.equals(c.status) && stale(c.startedAt, now) && c.attempts >= MAX_ATTEMPTS) {
            c.status = FAILED; c.finishedAt = now; c.errorMessage = "Ejecución interrumpida sin terminar.";
            return null;
        }
        if (!canRetake(c.status, c.attempts, c.startedAt, now)) return null;
        int taken = em.createQuery("update UtilizationCutEntity c set c.status=:running, c.attempts=c.attempts+1, c.startedAt=:now,"
                + " c.finishedAt=null, c.errorMessage=null, c.updatedAt=:now where c.id=:id and c.status=:status and c.attempts=:attempts")
            .setParameter("running", RUNNING).setParameter("now", now).setParameter("id", c.id)
            .setParameter("status", c.status).setParameter("attempts", c.attempts).executeUpdate();
        return taken == 1 ? c.id : null;
    }

    /** Se vuelve a calcular un corte fallido o interrumpido mientras le queden intentos. Un corte OK no se repite. */
    static boolean canRetake(String status, int attempts, Instant startedAt, Instant now) {
        if (attempts >= MAX_ATTEMPTS) return false;
        if (FAILED.equals(status)) return true;
        return RUNNING.equals(status) && stale(startedAt, now);
    }
    static boolean stale(Instant startedAt, Instant now) { return startedAt.plus(STALE_RUNNING).isBefore(now); }

    /**
     * Resumen de un corte para su registro (sin datos personales). processed: colaboradores guardados; computable: con
     * porcentaje de 56 días; failed: sin calcular por un error de datos; byStatus: estado de 56 días por causa.
     */
    public record CutSummary(int processed, int computable, int failed, Map<String,Integer> byStatus) {}

    /** Ámbito técnico de los cortes: la instancia-país (un corte cubre todas sus compañías). */
    public UUID scope() { return tenant.instanceCountryId(); }

    /**
     * Calcula el corte para todo el personal activo y todas las compañías de la instancia, guarda un resultado por
     * colaborador y lo marca OK. Todo en una transacción: si algo falla no queda un corte a medias.
     */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    @TransactionConfiguration(timeout = 900)
    public CutSummary computeAndSave(UUID cutId, Instant now) {
        UUID tenantId = tenant.instanceCountryId();
        UtilizationCutEntity cut = em.find(UtilizationCutEntity.class, cutId);
        List<EmployeeOperationalSnapshot> employees = EmployeeOperationalSnapshot.list(
            "instanceCountryId=?1 and employmentStatus='ACTIVE' order by employeeId", tenantId);
        Set<UUID> companies = Company.<Company>list("instanceCountryId=?1", tenantId).stream().map(c -> c.id).collect(Collectors.toSet());
        UtilizationDataService.Result result = data.calculate(tenantId, companies, employees, cut.periodStart);

        em.createQuery("delete from UtilizationCutAgentEntity a where a.cutId=:id").setParameter("id", cutId).executeUpdate();
        int saved = 0, computable = 0;
        Map<String,Integer> byStatus = new TreeMap<>();
        for (EmployeeOperationalSnapshot e : employees) {
            ShiftUtilization.AgentResult r = result.agents().get(e.employeeId);
            if (r == null) continue;
            byStatus.merge(r.p56().status().name(), 1, Integer::sum);
            if (r.p56().utilization() != null) computable++;
            UtilizationCutAgentEntity row = new UtilizationCutAgentEntity();
            row.instanceCountryId = tenantId; row.cutId = cutId; row.employeeId = e.employeeId; row.companyId = e.companyId;
            row.status = r.p56().status().name();
            row.resultJson = json(new AgentSnapshot(r, result.shifts().getOrDefault(e.employeeId, List.of())));
            row.persist();
            if (++saved % 500 == 0) { em.flush(); em.clear(); }
        }
        em.flush();
        em.clear();
        UtilizationCutEntity done = em.find(UtilizationCutEntity.class, cutId);
        done.status = OK; done.finishedAt = Instant.now(); done.processed = saved; done.failed = result.errors().size();
        done.errorMessage = result.errors().isEmpty() ? null : result.errors().size() + " colaborador(es) sin calcular. Primero: "
            + result.errors().entrySet().iterator().next();
        if (!result.errors().isEmpty()) byStatus.put("ERROR_DE_DATOS", result.errors().size());
        return new CutSummary(saved, computable, result.errors().size(), Map.copyOf(byStatus));
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void fail(UUID cutId, String message, Instant now) {
        UtilizationCutEntity c = em.find(UtilizationCutEntity.class, cutId);
        if (c == null || OK.equals(c.status)) return;
        c.status = FAILED; c.finishedAt = now;
        c.errorMessage = message == null ? null : message.length() > 2000 ? message.substring(0, 2000) : message;
    }

    /** Borra los cortes anteriores a la fecha (con sus resultados), salvo el último OK. */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public int purge(LocalDate before) {
        UUID tenantId = tenant.instanceCountryId();
        UtilizationCutEntity keep = latestOk(tenantId);
        return em.createQuery("delete from UtilizationCutEntity c where c.instanceCountryId=:tenant and c.cutDate<:before"
                + " and c.status<>:running and c.id<>:keep")
            .setParameter("tenant", tenantId).setParameter("before", before).setParameter("running", RUNNING)
            .setParameter("keep", keep == null ? new UUID(0, 0) : keep.id).executeUpdate();
    }

    // ── Lectura (dentro de la transacción de la consulta de la pantalla) ──

    /** Último corte OK con el aviso de un intento posterior fallido; null si todavía no hay ninguno. */
    public CutInfo latest() {
        UUID tenantId = tenant.instanceCountryId();
        UtilizationCutEntity ok = latestOk(tenantId);
        if (ok == null) return null;
        UtilizationCutEntity attempt = UtilizationCutEntity.<UtilizationCutEntity>find(
            "instanceCountryId=?1 order by startedAt desc", tenantId).firstResult();
        boolean failedAfter = attempt != null && !attempt.id.equals(ok.id) && attempt.startedAt.isAfter(ok.startedAt)
            && (FAILED.equals(attempt.status) || RUNNING.equals(attempt.status) && stale(attempt.startedAt, Instant.now()));
        return new CutInfo(ok.id, ok.cutDate, ok.slot, ok.periodStart, ok.periodEnd, ok.finishedAt, ok.processed, ok.failed,
            failedAfter ? attempt.cutDate : null, failedAfter ? attempt.slot : null, failedAfter ? attempt.startedAt : null);
    }

    /** Resultados del corte para los colaboradores pedidos. Un colaborador que no está en el corte no aparece. */
    public Map<UUID,AgentSnapshot> results(UUID cutId, Collection<UUID> employeeIds) {
        Map<UUID,AgentSnapshot> out = new HashMap<>();
        List<UUID> ids = new ArrayList<>(employeeIds);
        for (int i = 0; i < ids.size(); i += 1000)
            for (UtilizationCutAgentEntity row : UtilizationCutAgentEntity.<UtilizationCutAgentEntity>list(
                    "cutId=?1 and employeeId in ?2", cutId, ids.subList(i, Math.min(ids.size(), i + 1000)))) {
                try { out.put(row.employeeId, mapper.readValue(row.resultJson, AgentSnapshot.class)); }
                catch (JsonProcessingException ignored) { /* resultado ilegible: se muestra como fuera del corte */ }
            }
        return out;
    }

    private UtilizationCutEntity latestOk(UUID tenantId) {
        return UtilizationCutEntity.<UtilizationCutEntity>find("instanceCountryId=?1 and status=?2 order by finishedAt desc", tenantId, OK).firstResult();
    }
    private String json(AgentSnapshot snapshot) {
        try { return mapper.writeValueAsString(snapshot); }
        catch (JsonProcessingException e) { throw new IllegalStateException("No se pudo guardar el resultado de utilización", e); }
    }
}
