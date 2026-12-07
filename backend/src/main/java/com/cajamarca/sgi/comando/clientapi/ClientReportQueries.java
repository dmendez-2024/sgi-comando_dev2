package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Instant;
import java.util.*;

/**
 * IF01: novedades (incidentes, hallazgos y vulnerabilidades) aprobadas del alcance, de la más reciente a la más
 * antigua. Solo {@code APPROVED} y {@code FINALIZED}: lo pendiente, confirmado o descartado nunca sale (CR §IF01).
 *
 * <p>Línea de tiempo: REPORTED (created_at), las decisiones de {@code operator_operational_report_decision}
 * (CONFIRMED, APPROVED, FINALIZED), ROUTED_STC al aprobar cuando Comando la envió a STC y STC_STARTED
 * ({@code stc_start_date}). El nombre del actor sale del snapshot del empleado; nunca el usuario de ingreso.</p>
 *
 * <p>Un {@code pointId} o {@code clientId} fuera del alcance devuelve una página vacía (el contrato no define 404
 * para IF01).</p>
 */
@ApplicationScoped
public class ClientReportQueries {
    static final Set<String> TYPES = Set.of("INCIDENT", "FINDING", "VULNERABILITY");
    static final Set<String> STATUSES = Set.of("APPROVED", "FINALIZED");

    @Inject EntityManager em;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;

    private static final String FROM = """
        from operator_operational_report o
        join point pt on pt.id=o.point_id and pt.instance_country_id=o.instance_country_id
        """ + ClientSql.POINT_CLIENT;

    @Transactional
    public OperationalItemPage items(ClientRequest r, UUID clientId, UUID pointId, String type, String status,
                                     ClientParams.Range range, boolean includeOpen, ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        if (r.scope().empty()) return new OperationalItemPage(paging.page(), paging.size(), 0, null, List.of());
        StringBuilder where = new StringBuilder(" where o.instance_country_id=:t and o.status in ('APPROVED','FINALIZED') and ")
            .append(r.scope().points("pt"));
        if (clientId != null) where.append(" and cl.id=:client");
        if (pointId != null) where.append(" and pt.id=:point");
        if (type != null) where.append(" and o.report_type=:type");
        if (status != null) where.append(" and o.status=:status");
        List<String> window = new ArrayList<>();
        if (range.from() != null) window.add("o.occurred_at>=:from");
        if (range.to() != null) window.add("o.occurred_at<:to");
        if (!window.isEmpty()) {
            String inRange = String.join(" and ", window);
            // includeOpen: una novedad abierta (APPROVED) que ocurrió antes de from sigue visible.
            where.append(includeOpen && range.from() != null
                ? " and ((" + inRange + ") or (o.status='APPROVED' and o.occurred_at<:from))"
                : " and " + inRange);
        }

        long total = ClientSql.count(bind(em.createNativeQuery("select count(*) " + FROM + where), r, clientId, pointId, type, status, range));
        List<Object[]> rows = ClientSql.rows(bind(em.createNativeQuery("""
            select o.id, cl.id, pt.id, o.post_id, po.name, o.report_type, o.category, o.subcategory, o.title, o.description,
                   o.severity, o.status, o.routing_target, o.routing_status, o.routing_reference_id, o.stc_start_date,
                   o.stc_end_date, o.occurred_at, o.created_at, o.updated_at, o.source, e.full_name, ep.full_name,
                   pc.ats_location_x, pc.ats_location_y, o.reporter_name, o.plan_x, o.plan_y
            """ + FROM + """
            left join post po on po.id=o.post_id and po.instance_country_id=o.instance_country_id
            left join lateral (
              select c.ats_location_x, c.ats_location_y from post_operational_config c
              where c.post_id=o.post_id and c.instance_country_id=o.instance_country_id order by c.updated_at desc limit 1
            ) pc on true
            left join employee_operational_snapshot e on e.employee_id=o.employee_id and e.instance_country_id=o.instance_country_id
            left join lateral (
              select s.full_name from employee_operational_snapshot s
              where s.instance_country_id=o.instance_country_id and s.persona_id=o.reporter_persona_id limit 1
            ) ep on o.reporter_persona_id is not null
            """ + where + " order by o.occurred_at desc, o.id"), r, clientId, pointId, type, status, range)
            .setFirstResult(paging.offset()).setMaxResults(paging.size()));
        if (rows.isEmpty()) return new OperationalItemPage(paging.page(), paging.size(), total, null, List.of());

        List<UUID> ids = rows.stream().map(x -> Rows.uuid(x[0])).toList();
        Map<UUID, List<Object[]>> decisions = new HashMap<>();
        for (Object[] d : ClientSql.rows(em.createNativeQuery("""
            select d.report_id, d.action, d.created_at, d.actor_role, d.actor_username, e.full_name
            from operator_operational_report_decision d
            left join employee_operational_snapshot e on e.employee_id=d.actor_employee_id and e.instance_country_id=d.instance_country_id
            where d.instance_country_id=:t and d.report_id in (:ids)
            order by d.report_id, d.created_at, d.id
            """).setParameter("t", r.tenant()).setParameter("ids", ids)))
            decisions.computeIfAbsent(Rows.uuid(d[0]), k -> new ArrayList<>()).add(d);
        Map<UUID, List<EvidenceRef>> evidence = ClientSql.evidence(em, r.tenant(), """
            select e.target_id, e.id, e.content_type, e.captured_at from evidence_object e
            where e.instance_country_id=:t and e.target_type='OPERATIONAL_REPORT' and e.target_id in (:ids) and e.event_id=e.target_id
              and e.status in ('STORED','ATTACHED') and e.content_type like 'image/%'
            order by e.captured_at, e.id
            """, ids);

        List<OperationalItem> items = new ArrayList<>();
        for (Object[] x : rows) {
            UUID id = Rows.uuid(x[0]);
            String source = switch (Rows.str(x[20])) {
                case "SGI_CCC" -> "SGI_CCC";
                case "SGI_COMANDO" -> "SGI_COMANDO";
                default -> "SGI_OPERADOR_LOCAL";
            };
            String reporterName = Rows.text(x[21]) != null ? Rows.text(x[21]) : Rows.text(x[22]) != null ? Rows.text(x[22])
                : Rows.text(x[25]) != null ? Rows.text(x[25])
                : "SGI_CCC".equals(source) ? "SGI: Client Command Center" : "SGI_COMANDO".equals(source) ? "SGI Comando" : "Agente de seguridad";
            String target = "STC".equals(Rows.str(x[12])) ? "STC" : "NONE";
            String referenceId = Rows.text(x[14]);
            Instant stcStart = Rows.instant(x[15]), created = Rows.instant(x[18]);

            List<TimelineStep> timeline = new ArrayList<>();
            timeline.add(new TimelineStep(created, "REPORTED", reporterName));
            Instant approvedAt = null, finalizedAt = null;
            for (Object[] d : decisions.getOrDefault(id, List.of())) {
                String action = switch (Rows.str(d[1])) {
                    case "CONFIRM" -> "CONFIRMED";
                    case "APPROVE" -> "APPROVED";
                    case "FINALIZE" -> "FINALIZED";
                    default -> null;
                };
                if (action == null) continue;
                Instant at = Rows.instant(d[2]);
                // Un sistema (STC) firma con su nombre; una persona, con el nombre de su snapshot, nunca con su usuario.
                String actor = "SYSTEM".equals(Rows.str(d[3])) ? Rows.text(d[4]) : Rows.text(d[5]);
                timeline.add(new TimelineStep(at, action, actor));
                if ("APPROVED".equals(action)) approvedAt = at;
                if ("FINALIZED".equals(action)) finalizedAt = at;
            }
            if ("STC".equals(target) && referenceId != null) {
                Instant routedAt = approvedAt != null ? approvedAt : stcStart;
                if (routedAt != null) timeline.add(new TimelineStep(routedAt, "ROUTED_STC", null));
                if (stcStart != null) timeline.add(new TimelineStep(stcStart, "STC_STARTED", null));
            }
            if (finalizedAt == null && "FINALIZED".equals(Rows.str(x[11]))) {
                finalizedAt = Rows.instant(x[19]);
                if (finalizedAt != null) timeline.add(new TimelineStep(finalizedAt, "FINALIZED", null));
            }
            timeline.removeIf(s -> s.at() == null);
            timeline.sort(Comparator.comparing(TimelineStep::at).thenComparingInt(s -> ORDER.indexOf(s.action())));

            // Posición elegida en el plano al reportar (CCC); si no hay, la del puesto.
            boolean chosen = Rows.unit(x[26]) != null && Rows.unit(x[27]) != null;
            Double px = Rows.unit(x[chosen ? 26 : 23]), py = Rows.unit(x[chosen ? 27 : 24]);
            items.add(new OperationalItem(id, Rows.uuid(x[1]), Rows.uuid(x[2]), Rows.uuid(x[3]), Rows.text(x[4]), Rows.str(x[5]),
                Rows.str(x[6]), Rows.text(x[7]), Rows.str(x[8]), Rows.text(x[9]), Rows.str(x[10]), Rows.str(x[11]),
                new Routing(target, Rows.text(x[13]), referenceId, stcStart, Rows.instant(x[16])),
                Rows.instant(x[17]), approvedAt, finalizedAt, Rows.instant(x[19]), new Reporter(reporterName, source),
                px == null || py == null ? null : new PlanPosition(px, py), null, timeline, evidence.getOrDefault(id, List.of())));
        }
        return new OperationalItemPage(paging.page(), paging.size(), total, null, items);
    }

    /**
     * Enviada a STC con las mismas reglas que el CCC (ComandoMapper.sentToStc): destino STC y referencia, inicio o un
     * estado de envío. Debe coincidir con lo que entrega {@link #items} en {@code routing}.
     */
    private static final String SENT_TO_STC = """
        (o.routing_target='STC' and (nullif(btrim(o.routing_reference_id),'') is not null or o.stc_start_date is not null
          or upper(btrim(coalesce(o.routing_status,''))) in ('SENT','DELIVERED','ACCEPTED','IN_PROGRESS','STARTED','DONE','COMPLETED')))""";
    private static final String CRITICAL = "upper(coalesce(o.severity,'')) in ('CRITICAL','HIGH')";

    /**
     * Novedades abiertas (APPROVED) por Punto del alcance: abiertas, críticas (CRITICAL o HIGH) y críticas que son
     * incidentes no enviados a STC (las alertas del CCC). Los Puntos sin novedades abiertas no salen.
     */
    @Transactional
    public OperationalItemSummaryPage summary(ClientRequest r, UUID clientId, UUID pointId) {
        ClientSql.timeout(em, timeoutMs);
        if (r.scope().empty()) return new OperationalItemSummaryPage(0, 0, 0, null, List.of());
        StringBuilder where = new StringBuilder(" where o.instance_country_id=:t and o.status='APPROVED' and ")
            .append(r.scope().points("pt"));
        if (clientId != null) where.append(" and cl.id=:client");
        if (pointId != null) where.append(" and pt.id=:point");
        List<Object[]> rows = ClientSql.rows(bind(em.createNativeQuery(
            "select pt.id, count(*), count(*) filter (where " + CRITICAL + "), count(*) filter (where " + CRITICAL
            + " and upper(coalesce(o.report_type,'')) not in ('FINDING','VULNERABILITY') and not " + SENT_TO_STC + ") "
            + FROM + where + " group by pt.id order by pt.id"), r, clientId, pointId, null, null, new ClientParams.Range(null, null)));
        List<PointOperationalItemSummary> items = rows.stream().map(x -> new PointOperationalItemSummary(Rows.uuid(x[0]),
            ((Number) x[1]).intValue(), ((Number) x[2]).intValue(), ((Number) x[3]).intValue())).toList();
        return new OperationalItemSummaryPage(0, items.size(), items.size(), null, items);
    }

    /** Orden de pasos con el mismo instante (p. ej. APPROVED y ROUTED_STC). */
    private static final List<String> ORDER = List.of("REPORTED", "CONFIRMED", "APPROVED", "ROUTED_STC", "STC_STARTED", "FINALIZED");

    private static Query bind(Query q, ClientRequest r, UUID clientId, UUID pointId, String type, String status, ClientParams.Range range) {
        ClientSql.scoped(q, r);
        if (clientId != null) q.setParameter("client", clientId);
        if (pointId != null) q.setParameter("point", pointId);
        if (type != null) q.setParameter("type", type);
        if (status != null) q.setParameter("status", status);
        if (range.from() != null) q.setParameter("from", range.from());
        if (range.to() != null) q.setParameter("to", range.to());
        return q;
    }
}
