package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Instant;
import java.util.*;

/**
 * IF03 · Resultado del sorteo de puestos (solo lectura). Lista los sorteos APLICADOS de los puntos del alcance del
 * usuario, con el puesto definitivo de cada agente. Un sorteo puede abarcar varios puntos: sale una fila por punto de destino
 * visible, solo con los puestos de ese punto; nunca se informa que hay otros puntos, su cantidad ni el puesto de origen. Un punto fuera del alcance responde 404, igual que el resto de la API.
 * Cliente no puede configurar, ejecutar ni modificar el sorteo: esta clase solo tiene consultas.
 */
@ApplicationScoped
public class ClientPositionDrawQueries {
    @Inject EntityManager em;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;

    private record DrawPoint(UUID drawId, UUID pointId) {}

    @Transactional
    public PositionDrawPage draws(ClientRequest r, UUID pointId, ClientParams.Range range, ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        if (r.scope().empty()) return new PositionDrawPage(paging.page(), paging.size(), 0, null, List.of());
        String from = " from shift_draw d join lateral (select distinct e.to_point_id from shift_draw_entry e"
            + " where e.instance_country_id=d.instance_country_id and e.draw_id=d.id) dp on true"
            + " join point pt on pt.id=dp.to_point_id and pt.instance_country_id=d.instance_country_id "
            + ClientSql.POINT_CLIENT
            + " where " + r.scope().points("pt") + " and d.status='APPLIED' and d.relevo_starts_at>=:from and d.relevo_starts_at<:to"
            + (pointId != null ? " and pt.id=:point" : "");
        var count = ClientSql.scoped(em.createNativeQuery("select count(*)" + from), r);
        var page = ClientSql.scoped(em.createNativeQuery(
            "select d.id, pt.id as point_id, d.relevo_key, d.relevo_starts_at, d.executed_at" + from
            + " order by d.relevo_starts_at, pt.code, d.id"), r);
        for (var q : List.of(count, page)) {
            q.setParameter("from", range.from()).setParameter("to", range.to());
            if (pointId != null) q.setParameter("point", pointId);
        }
        long total = ClientSql.count(count);
        List<Object[]> rows = ClientSql.rows(page.setFirstResult(paging.offset()).setMaxResults(paging.size()));
        if (rows.isEmpty()) return new PositionDrawPage(paging.page(), paging.size(), total, null, List.of());

        List<UUID> drawIds = rows.stream().map(x -> Rows.uuid(x[0])).distinct().toList();
        Map<DrawPoint, List<PositionDrawAssignment>> byDraw = new HashMap<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select e.draw_id, e.to_post_id, po.code || ' · ' || po.name, e.employee_id, em.full_name, so.starts_at, so.shift_name, e.to_point_id
            from shift_draw_entry e
            join post po on po.id=e.to_post_id and po.instance_country_id=e.instance_country_id
            join shift_occurrence so on so.id=e.to_shift_id and so.instance_country_id=e.instance_country_id
            left join employee_operational_snapshot em on em.employee_id=e.employee_id and em.instance_country_id=e.instance_country_id
            where e.instance_country_id=:t and e.draw_id in (:ids)
            order by so.starts_at, po.code, po.id
            """).setParameter("t", r.tenant()).setParameter("ids", drawIds)))
            byDraw.computeIfAbsent(new DrawPoint(Rows.uuid(x[0]), Rows.uuid(x[7])), k -> new ArrayList<>())
                .add(new PositionDrawAssignment(Rows.uuid(x[1]), Rows.str(x[2]), Rows.uuid(x[3]), Rows.str(x[4]), Rows.instant(x[5]), Rows.str(x[6])));
        List<PositionDrawResult> items = new ArrayList<>();
        for (Object[] x : rows) {
            DrawPoint id = new DrawPoint(Rows.uuid(x[0]), Rows.uuid(x[1]));
            items.add(new PositionDrawResult(Rows.uuid(x[1]), Rows.str(x[2]), Rows.instant(x[3]), Rows.instant(x[4]),
                byDraw.getOrDefault(id, List.of())));
        }
        return new PositionDrawPage(paging.page(), paging.size(), total, null, items);
    }
}
