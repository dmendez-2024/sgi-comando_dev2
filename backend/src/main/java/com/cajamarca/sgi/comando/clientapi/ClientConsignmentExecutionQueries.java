package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import com.cajamarca.sgi.comando.consignments.ConsignmentExecutionResource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

/**
 * IF04 · Consignas · Ejecuciones: las mismas filas que la pantalla de Consignas de Comando
 * ({@code /api/consignments/executions}), con solo las columnas de su tabla.
 * <ul>
 *   <li>Filas: el índice liviano de la bandeja ({@link ConsignmentExecutionResource#INDEX_SQL}): consignas ad-hoc
 *       pendientes de revisión y cumplidas, relevos (registrados, iniciados y cierres de puesto) y patrullas con
 *       protocolo. El estado (IN_PROGRESS, COMPLETED, OVERDUE, PENDING, CRITICAL, MISSING) es el del índice, el mismo
 *       que ve Comando.</li>
 *   <li>Alcance: los puntos del cliente ({@link ClientScope#points}), no las compañías del usuario de Comando.</li>
 *   <li>Rango: por {@code started_at} (inicio real), como la pantalla. Orden: más reciente primero.</li>
 *   <li>Ventana, resultado y progreso: del {@code data} de la vista {@code consignment_execution_inbox}, con las mismas
 *       reglas que la pantalla (ConsignasExecution.tsx: reviewRequestToExecution, completedConsignmentToExecution,
 *       reliefToExecution, postClosureToExecution y patrolExecutionToExecution).</li>
 * </ul>
 */
@ApplicationScoped
public class ClientConsignmentExecutionQueries {
    static final Set<String> TYPES = Set.of("RELIEF", "PATROL", "ADHOC");
    static final Set<String> STATUSES = Set.of("IN_PROGRESS", "COMPLETED", "OVERDUE", "PENDING", "CRITICAL", "MISSING");

    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;

    private static final String KEYS = """
        select ix.id, ix.started_at, ix.status, ix.type, ix.code, ix.name, ix.company, cl.id, ix.client, ix.city, pt.id,
               ix.point, ix.post, ix.responsible
        from """ + ConsignmentExecutionResource.INDEX_SQL.replace(") inbox_index", ") ix") + """
        join post po on po.id=ix.post_id and po.instance_country_id=ix.instance_country_id
        join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
        """ + ClientSql.POINT_CLIENT + """
        where ix.instance_country_id=:t and ix.started_at>=:from and ix.started_at<:to and {{WHERE}}
        """;

    @Transactional
    public ConsignmentExecutionPage executions(ClientRequest r, UUID pointId, String type, String status,
                                               ClientParams.Range range, ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        if (r.scope().empty()) return new ConsignmentExecutionPage(paging.page(), paging.size(), 0, null, List.of());
        StringBuilder where = new StringBuilder(r.scope().points("pt"));
        if (pointId != null) where.append(" and pt.id=:point");
        if (type != null) where.append(" and ix.type=:type");
        if (status != null) where.append(" and ix.status=:status");
        // replace y no formatted: el índice trae texto SQL que no debe pasar por String.format.
        String keys = KEYS.replace("{{WHERE}}", where);

        long total = ClientSql.count(bind(em.createNativeQuery("select count(*) from (" + keys + ") k"), r, pointId, type, status, range));
        List<Object[]> page = ClientSql.rows(bind(em.createNativeQuery(keys + " order by ix.started_at desc, ix.id"), r, pointId, type, status, range)
            .setFirstResult(paging.offset()).setMaxResults(paging.size()));
        if (page.isEmpty()) return new ConsignmentExecutionPage(paging.page(), paging.size(), total, null, List.of());

        Map<String, Object[]> details = new HashMap<>();
        List<String> ids = page.stream().map(x -> Rows.str(x[0])).toList();
        for (Object[] d : ClientSql.rows(em.createNativeQuery("""
                select id, source, data::text from consignment_execution_inbox where instance_country_id=:t and id in (:ids)
                """).setParameter("t", r.tenant()).setParameter("ids", ids))) {
            details.put(Rows.str(d[0]), d);
        }
        List<ConsignmentExecution> items = new ArrayList<>();
        for (Object[] x : page) {
            String id = Rows.str(x[0]), st = Rows.str(x[2]);
            Object[] d = details.get(id);
            Columns c = d == null ? Columns.fallback(Rows.instant(x[1])) : columns(Rows.str(d[1]), read(Rows.str(d[2])), st);
            items.add(new ConsignmentExecution(id, Rows.str(x[3]), Rows.text(x[4]), Rows.text(x[5]), Rows.text(x[6]),
                Rows.uuid(x[7]), Rows.text(x[8]), Rows.text(x[9]), Rows.uuid(x[10]), Rows.text(x[11]), Rows.text(x[12]),
                Rows.text(x[13]), c.start() == null ? Rows.instant(x[1]) : c.start(), c.end(), st, c.result(),
                c.current(), c.total()));
        }
        return new ConsignmentExecutionPage(paging.page(), paging.size(), total, null, items);
    }

    private static Query bind(Query q, ClientRequest r, UUID pointId, String type, String status, ClientParams.Range range) {
        ClientSql.scoped(q, r).setParameter("from", range.from()).setParameter("to", range.to());
        if (pointId != null) q.setParameter("point", pointId);
        if (type != null) q.setParameter("type", type);
        if (status != null) q.setParameter("status", status);
        return q;
    }

    record Columns(Instant start, Instant end, String result, int current, int total) {
        static Columns fallback(Instant start) {
            return new Columns(start, null, null, 0, 1);
        }
    }

    /** Ventana, resultado y progreso con las reglas de la pantalla de Consignas de Comando, según la fuente. */
    static Columns columns(String source, JsonNode d, String status) {
        return switch (source == null ? "" : source) {
            case "REVIEW" -> {
                Instant at = at(d, "submittedAt");
                String schedule = text(d, "schedule"), window = "Horario".equals(schedule) && text(d, "startTime") != null && text(d, "endTime") != null
                    ? text(d, "startTime") + "–" + text(d, "endTime") : schedule != null ? schedule : "Todo el tiempo";
                yield new Columns(at, at, "Pendiente de revisión · " + window, 0, 1);
            }
            case "COMPLIANCE" -> {
                Instant confirmed = at(d, "confirmedAt"), executed = at(d, "executedAt");
                yield new Columns(executed != null ? executed : confirmed, confirmed, "Cumplida · " + nz(text(d, "protocolCode")), 1, 1);
            }
            case "PATROL" -> {
                int done = d.path("completedCheckpoints").asInt(0), total = d.path("totalCheckpoints").asInt(0);
                yield new Columns(at(d, "startedAt"), at(d, "finishedAt"), done + "/" + total + " hitos · " + nz(text(d, "protocolCode")), done, total);
            }
            case "RELIEF" -> {
                JsonNode event = d.path("event");
                Instant received = at(d, "receivedAt"), started = at(d, "startedAt"), executed = at(event, "executedAt");
                boolean finished = received != null;
                Instant start = started != null ? started : executed != null ? executed : received;
                Instant end = !finished ? null : started != null ? (executed != null ? executed : received) : received;
                String result;
                if (!finished) result = "OVERDUE".equals(status) ? "Relevo vencido sin finalizar" : "Relevo en curso";
                else if ("OPENING_WITHOUT_PREVIOUS_SHIFT".equals(text(event, "reliefMode"))) result = "Inicio de puesto sin turno anterior";
                else if (event.path("unilateral").asBoolean(false)) result = "Relevo unilateral registrado";
                else result = "Relevo registrado";
                yield new Columns(start, end, result, finished ? 2 : 1, 2);
            }
            case "CLOSURE" -> {
                Instant at = at(d, "confirmedAt");
                yield new Columns(at, at, "Cierre sin agente entrante", 1, 1);
            }
            default -> new Columns(null, null, null, 0, 1);
        };
    }

    private JsonNode read(String raw) {
        try {
            return raw == null ? mapper.createObjectNode() : mapper.readTree(raw);
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isMissingNode() || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }

    private static String nz(String s) {
        return s == null ? "—" : s;
    }

    /** Fecha del {@code data} (jsonb: con zona; sin zona se toma como UTC). Ilegible o vacía: null. */
    static Instant at(JsonNode n, String field) {
        String v = text(n, field);
        if (v == null) return null;
        try {
            return OffsetDateTime.parse(v).toInstant();
        } catch (Exception e) {
            try {
                return LocalDateTime.parse(v).toInstant(ZoneOffset.UTC);
            } catch (Exception ignored) {
                return null;
            }
        }
    }
}
