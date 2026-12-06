package com.cajamarca.sgi.comando.clientapi;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Utilidades SQL compartidas por las consultas de la API del CCC. */
final class ClientSql {
    private ClientSql() {}

    /** Tablas de un punto visible con su servicio y su cliente (alias pt, sv, cl). */
    static final String POINT_CLIENT = """
        join service sv on sv.id=pt.service_id and sv.instance_country_id=pt.instance_country_id
        join client cl on cl.id=sv.client_id and cl.instance_country_id=pt.instance_country_id
        """;

    /**
     * Límite de tiempo de las consultas de esta transacción (una consulta pesada no debe tomar el pool de Comando) y JIT
     * apagado. Las uniones de la API del cliente tienen cientos de expresiones y un costo estimado de millones, muy por
     * encima de jit_optimize_above_cost/jit_inline_above_cost: PostgreSQL compilaba con LLVM unas 600 funciones en cada
     * llamada, 17 s de JIT para 1–2 s de ejecución (IF04 /orders y /orders/summary con volumen de producción,
     * docs/perf/REPORTE_TIMEOUT_ORDERS.md). Las dos opciones valen solo hasta el fin de la transacción.
     */
    static void timeout(EntityManager em, int ms) {
        em.createNativeQuery("select set_config('jit', 'off', true)").getSingleResult();
        if (ms <= 0) return;
        em.createNativeQuery("select set_config('statement_timeout', :v, true)").setParameter("v", String.valueOf(ms)).getSingleResult();
    }

    @SuppressWarnings("unchecked")
    static List<Object[]> rows(Query q) {
        return (List<Object[]>) q.getResultList();
    }

    static long count(Query q) {
        return ((Number) q.getSingleResult()).longValue();
    }

    /** Agrega :t y el alcance a la consulta. */
    static Query scoped(Query q, ClientRequest r) {
        q.setParameter("t", r.tenant());
        r.scope().bind(q);
        return q;
    }

    /** 404 si el punto no existe o no está en el alcance (contrato, regla 2: nunca 403). */
    static void requireVisiblePoint(EntityManager em, ClientRequest r, UUID pointId) {
        if (pointId == null) return;
        if (r.scope().empty()) throw ClientApiException.notFound();
        Query q = scoped(em.createNativeQuery("select 1 from point pt where pt.id=:point and " + r.scope().points("pt")), r)
            .setParameter("point", pointId).setMaxResults(1);
        if (q.getResultList().isEmpty()) throw ClientApiException.notFound();
    }

    /** 404 si el cliente no tiene puntos en el alcance. */
    static void requireVisibleClient(EntityManager em, ClientRequest r, UUID clientId) {
        if (clientId == null) return;
        if (r.scope().empty()) throw ClientApiException.notFound();
        Query q = scoped(em.createNativeQuery("select 1 from point pt " + POINT_CLIENT + " where cl.id=:client and "
            + r.scope().points("pt")), r).setParameter("client", clientId).setMaxResults(1);
        if (q.getResultList().isEmpty()) throw ClientApiException.notFound();
    }

    /**
     * Fotos agrupadas por la primera columna de la consulta: (clave, evidence_object.id, content_type, captured_at).
     * La consulta usa :t y :ids.
     */
    static Map<UUID, List<ClientApiDto.EvidenceRef>> evidence(EntityManager em, UUID tenant, String sql, Collection<UUID> ids) {
        Map<UUID, List<ClientApiDto.EvidenceRef>> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        for (Object[] row : rows(em.createNativeQuery(sql).setParameter("t", tenant).setParameter("ids", ids))) {
            UUID key = Rows.uuid(row[0]);
            List<ClientApiDto.EvidenceRef> list = out.computeIfAbsent(key, k -> new ArrayList<>());
            UUID evidenceId = Rows.uuid(row[1]);
            if (list.stream().noneMatch(e -> e.evidenceId().equals(evidenceId)))
                list.add(new ClientApiDto.EvidenceRef(evidenceId, Rows.str(row[2]), Rows.instant(row[3])));
        }
        return out;
    }

    /** Fotos de task_execution (Bitácora, Hitos de patrulla, Consignas) unidas a evidence_object. */
    static final String TASK_EVIDENCE = """
        join task_execution_evidence tee on tee.task_execution_id=te.id
        join evidence_object e on e.id=tee.evidence_id and e.instance_country_id=te.instance_country_id
          and e.status in ('STORED','ATTACHED') and e.content_type like 'image/%'
        """;

    /** Nombres de empleados (employee_operational_snapshot.full_name). */
    static Map<UUID, String> employeeNames(EntityManager em, UUID tenant, Collection<UUID> employeeIds) {
        Map<UUID, String> out = new LinkedHashMap<>();
        List<UUID> ids = employeeIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return out;
        for (Object[] row : rows(em.createNativeQuery("""
            select employee_id, full_name from employee_operational_snapshot where instance_country_id=:t and employee_id in (:ids)
            """).setParameter("t", tenant).setParameter("ids", ids)))
            out.putIfAbsent(Rows.uuid(row[0]), Rows.text(row[1]));
        return out;
    }

    /** Persona con nombre; {@code fallback} cuando no hay nombre (null = sin persona). */
    static ClientApiDto.PersonRef person(UUID employeeId, String name, String fallback) {
        String n = name == null || name.isBlank() ? fallback : name.trim();
        if (n == null) return null;
        return new ClientApiDto.PersonRef(employeeId, n);
    }
}
