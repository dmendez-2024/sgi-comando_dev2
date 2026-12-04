package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * IF02 (puntos del alcance) e IF09 (plano ATS vigente). Fuentes: point → service → client, company, post +
 * post_operational_config + post_shift_template, ats_point_package (is_current), company.responsible_employee_id,
 * Puesto de Supervisión vigente (coordination_post + supervision_route + shift_occurrence + operational_assignment)
 * y obsint_point_monitor.
 */
@ApplicationScoped
public class ClientPointQueries {
    /** Zona horaria por país cuando CORE no dejó la de la Instancia País (core_instance_country_snapshot). */
    private static final Map<String, String> ZONES = Map.of("PE", "America/Lima", "EC", "America/Guayaquil",
        "CO", "America/Bogota", "CL", "America/Santiago", "BO", "America/La_Paz", "MX", "America/Mexico_City",
        "PA", "America/Panama", "AR", "America/Argentina/Buenos_Aires");

    @Inject EntityManager em;
    @Inject ClientMediaSigner signer;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;
    @ConfigProperty(name = "sgi.client-api.plan-url-ttl", defaultValue = "PT10M") Duration planUrlTtl;

    // ---------- IF02 ----------
    @Transactional
    public PointPage points(ClientRequest r, UUID clientId, UUID pointId, ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        Context context = context(r.tenant());
        ScopeInfo scope = new ScopeInfo(r.scope().type, r.scope().id, r.scope().label);
        ClientSql.requireVisiblePoint(em, r, pointId);
        ClientSql.requireVisibleClient(em, r, clientId);
        if (r.scope().empty()) return new PointPage(paging.page(), paging.size(), 0, null, context, scope, List.of());

        String where = " where " + r.scope().points("pt") + (clientId != null ? " and cl.id=:client" : "")
            + (pointId != null ? " and pt.id=:point" : "");
        long total = ClientSql.count(filters(ClientSql.scoped(em.createNativeQuery(
            "select count(*) from point pt " + ClientSql.POINT_CLIENT + where), r), clientId, pointId));
        Query page = filters(ClientSql.scoped(em.createNativeQuery("""
            select pt.id, pt.code, pt.name, pt.status, pt.province, pt.city, cl.id, cl.code, cl.name, sv.id, sv.code, sv.name,
                   co.id, co.code, co.name, co.responsible_employee_id
            from point pt
            """ + ClientSql.POINT_CLIENT + """
            left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
            """ + where + " order by cl.name, cl.id, pt.code, pt.id"), r), clientId, pointId);
        page.setFirstResult(paging.offset()).setMaxResults(paging.size());
        List<Object[]> rows = ClientSql.rows(page);
        if (rows.isEmpty()) return new PointPage(paging.page(), paging.size(), total, null, context, scope, List.of());

        List<UUID> pointIds = rows.stream().map(x -> Rows.uuid(x[0])).toList();
        Map<UUID, List<PostSummary>> posts = posts(r.tenant(), pointIds);
        Map<UUID, SitePlanSummary> plans = plans(r.tenant(), pointIds);
        Map<UUID, PersonRef> supervisors = supervisors(r.tenant(), pointIds, r.now());
        Map<UUID, PersonRef> monitors = monitors(r.tenant(), pointIds);
        Map<UUID, String> coordinatorNames = ClientSql.employeeNames(em, r.tenant(), rows.stream().map(x -> Rows.uuid(x[15])).toList());

        List<ClientPoint> items = new ArrayList<>();
        for (Object[] x : rows) {
            UUID id = Rows.uuid(x[0]);
            List<PostSummary> pointPosts = posts.getOrDefault(id, List.of());
            UUID coordinator = Rows.uuid(x[15]);
            items.add(new ClientPoint(id, Rows.str(x[1]), Rows.str(x[2]), Rows.str(x[3]), Rows.text(x[4]), Rows.text(x[5]), null,
                new Ref(Rows.uuid(x[6]), Rows.str(x[7]), Rows.str(x[8])),
                new Ref(Rows.uuid(x[9]), Rows.str(x[10]), Rows.str(x[11])),
                x[12] == null ? null : new Ref(Rows.uuid(x[12]), Rows.str(x[13]), Rows.str(x[14])),
                centroid(pointPosts), pointPosts, plans.get(id),
                new Responsibles(coordinator == null ? null : ClientSql.person(coordinator, coordinatorNames.get(coordinator), null),
                    supervisors.get(id), monitors.get(id))));
        }
        return new PointPage(paging.page(), paging.size(), total, null, context, scope, items);
    }

    private static Query filters(Query q, UUID clientId, UUID pointId) {
        if (clientId != null) q.setParameter("client", clientId);
        if (pointId != null) q.setParameter("point", pointId);
        return q;
    }

    /** Instancia País de este despliegue (instance_country_context) con su zona horaria. */
    Context context(UUID tenant) {
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select c.country_iso_alpha2, (select s.timezone from core_instance_country_snapshot s where s.instance_country_id=c.instance_country_id limit 1)
            from instance_country_context c where c.singleton_key=1
            """));
        String iso = rows.isEmpty() ? null : Rows.text(rows.getFirst()[0]);
        String zone = rows.isEmpty() ? null : Rows.text(rows.getFirst()[1]);
        if (zone != null) {
            try { java.time.ZoneId.of(zone); } catch (Exception e) { zone = null; }
        }
        if (zone == null) zone = iso == null ? "UTC" : ZONES.getOrDefault(iso.toUpperCase(Locale.ROOT), "UTC");
        return new Context(tenant, iso == null ? null : iso.toUpperCase(Locale.ROOT), zone);
    }

    private Map<UUID, List<PostSummary>> posts(UUID t, List<UUID> pointIds) {
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select po.point_id, po.id, po.code, po.name, po.format, po.config_status, pc.post_type, pc.latitude, pc.longitude,
                   pc.ats_location_x, pc.ats_location_y
            from post po
            left join lateral (
              select c.post_type, c.latitude, c.longitude, c.ats_location_x, c.ats_location_y from post_operational_config c
              where c.post_id=po.id and c.instance_country_id=po.instance_country_id order by c.updated_at desc limit 1
            ) pc on true
            where po.instance_country_id=:t and po.point_id in (:points)
            order by po.code, po.id
            """).setParameter("t", t).setParameter("points", pointIds));
        List<UUID> postIds = rows.stream().map(x -> Rows.uuid(x[1])).toList();
        Map<UUID, List<ShiftTemplate>> shifts = new HashMap<>();
        if (!postIds.isEmpty()) {
            // Las horas del turno salen como texto HH:mm: leídas como time, el driver las corre con la zona horaria del JVM.
            for (Object[] s : ClientSql.rows(em.createNativeQuery("""
                select st.post_id, st.shift_code, st.shift_name, to_char(st.start_time, 'HH24:MI'), to_char(st.end_time, 'HH24:MI'), st.day_mask
                from post_shift_template st
                where st.instance_country_id=:t and st.active=true and st.post_id in (:posts)
                  and (st.effective_from_date is null or st.effective_from_date<=current_date)
                order by st.start_time, st.shift_code
                """).setParameter("t", t).setParameter("posts", postIds)))
                shifts.computeIfAbsent(Rows.uuid(s[0]), k -> new ArrayList<>())
                    .add(new ShiftTemplate(Rows.str(s[1]), Rows.str(s[2]), Rows.hhmm(s[3]), Rows.hhmm(s[4]), Rows.integer(s[5])));
        }
        Map<UUID, List<PostSummary>> out = new HashMap<>();
        for (Object[] x : rows) {
            Double lat = Rows.dbl(x[7]), lng = Rows.dbl(x[8]), px = Rows.unit(x[9]), py = Rows.unit(x[10]);
            UUID postId = Rows.uuid(x[1]);
            out.computeIfAbsent(Rows.uuid(x[0]), k -> new ArrayList<>()).add(new PostSummary(postId, Rows.str(x[2]), Rows.str(x[3]),
                Rows.text(x[6]), Rows.text(x[4]), Rows.text(x[5]),
                lat == null || lng == null ? null : new GeoPosition(lat, lng),
                px == null || py == null ? null : new PlanPosition(px, py),
                shifts.getOrDefault(postId, List.of())));
        }
        return out;
    }

    /** El punto no tiene coordenadas propias (CR §5.1): se entrega el centro de las de sus puestos. */
    static Location centroid(List<PostSummary> posts) {
        List<GeoPosition> geo = posts.stream().map(PostSummary::geo).filter(Objects::nonNull).toList();
        if (geo.isEmpty()) return new Location(null, null, "NONE");
        double lat = geo.stream().mapToDouble(GeoPosition::latitude).average().orElse(0);
        double lng = geo.stream().mapToDouble(GeoPosition::longitude).average().orElse(0);
        return new Location(lat, lng, "POSTS_CENTROID");
    }

    private Map<UUID, SitePlanSummary> plans(UUID t, List<UUID> pointIds) {
        Map<UUID, SitePlanSummary> out = new HashMap<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select ap.point_id, ap.id, ap.revision_no, ap.plan_width_px, ap.plan_height_px, ap.plan_sha256, ap.published_at
            from ats_point_package ap where ap.instance_country_id=:t and ap.is_current=true and ap.point_id in (:points)
            order by ap.revision_no desc
            """).setParameter("t", t).setParameter("points", pointIds)))
            out.putIfAbsent(Rows.uuid(x[0]), new SitePlanSummary(Rows.uuid(x[1]), Rows.intOr(x[2], 0), Rows.integer(x[3]),
                Rows.integer(x[4]), Rows.text(x[5]), Rows.instant(x[6])));
        return out;
    }

    /**
     * Supervisor vigente del punto: la persona asignada al turno en curso del Puesto de Supervisión (p. ej. SUP-001) cuya
     * Ruta de Supervisión incluye el punto. Misma asignación que la dotación (IF03): plan PUBLISHED o CLOSED, no REMOVED,
     * la más reciente, y el reemplazo ({@code actual_employee_id}) si lo hay. El turno usa la Ruta con la que se generó;
     * si no la tiene, la Ruta activa del Puesto. No es {@code point_responsibility}: ese es el Agente responsable del
     * punto en el plan, no su supervisor. Sin turno de supervisión asignado ahora, el punto queda sin supervisor.
     */
    private Map<UUID, PersonRef> supervisors(UUID t, List<UUID> pointIds, Instant now) {
        Map<UUID, PersonRef> out = new HashMap<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select rp.point_id, coalesce(a.actual_employee_id, a.employee_id), e.full_name
            from supervision_route_point rp
            join supervision_route sr on sr.id=rp.route_id and sr.instance_country_id=rp.instance_country_id
              and sr.status in ('ACTIVE','REPLACED')
            join coordination_post cp on cp.id=sr.coordination_post_id and cp.instance_country_id=sr.instance_country_id
              and cp.post_type='SUPERVISION'
            join shift_occurrence sh on sh.instance_country_id=cp.instance_country_id and sh.coordination_post_id=cp.id
              and (sh.supervision_route_id=sr.id or (sh.supervision_route_id is null and sr.status='ACTIVE'))
              and sh.starts_at<=:now and sh.ends_at>:now
            join lateral (
              select x.actual_employee_id, x.employee_id from operational_assignment x
              join assignment_plan ap on ap.id=x.assignment_plan_id and ap.instance_country_id=x.instance_country_id
                and ap.status in ('PUBLISHED','CLOSED')
              where x.instance_country_id=sh.instance_country_id and x.shift_occurrence_id=sh.id and x.status<>'REMOVED'
                and coalesce(x.actual_employee_id, x.employee_id) is not null
              order by x.updated_at desc, x.id limit 1
            ) a on true
            left join employee_operational_snapshot e on e.instance_country_id=sh.instance_country_id
              and e.employee_id=coalesce(a.actual_employee_id, a.employee_id)
            where rp.instance_country_id=:t and rp.point_id in (:points)
            order by rp.point_id, sh.starts_at desc, sh.id
            """).setParameter("t", t).setParameter("points", pointIds).setParameter("now", now))) {
            PersonRef p = ClientSql.person(Rows.uuid(x[1]), Rows.text(x[2]), null);
            if (p != null) out.putIfAbsent(Rows.uuid(x[0]), p);
        }
        return out;
    }

    private Map<UUID, PersonRef> monitors(UUID t, List<UUID> pointIds) {
        Map<UUID, PersonRef> out = new HashMap<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select m.point_id, m.employee_id, e.full_name from obsint_point_monitor m
            left join employee_operational_snapshot e on e.employee_id=m.employee_id and e.instance_country_id=m.instance_country_id
            where m.instance_country_id=:t and m.point_id in (:points) order by m.updated_at desc
            """).setParameter("t", t).setParameter("points", pointIds))) {
            PersonRef p = ClientSql.person(Rows.uuid(x[1]), Rows.text(x[2]), null);
            if (p != null) out.putIfAbsent(Rows.uuid(x[0]), p);
        }
        return out;
    }

    // ---------- IF09 ----------
    /** Vigencia de la URL del plano: {@code sgi.client-api.plan-url-ttl} (10 minutos por defecto, máximo 1 hora). */
    Duration maxPlanTtl() {
        if (planUrlTtl == null || planUrlTtl.isNegative() || planUrlTtl.isZero()) return Duration.ofMinutes(10);
        return planUrlTtl.compareTo(Duration.ofHours(1)) > 0 ? Duration.ofHours(1) : planUrlTtl;
    }

    @Transactional
    public SitePlan sitePlan(ClientRequest r, UUID pointId) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select ap.id, ap.revision_no, ap.plan_level_code, ap.plan_level_name, ap.plan_width_px, ap.plan_height_px,
                   ap.plan_content_type, ap.plan_sha256, ap.published_at
            from ats_point_package ap where ap.instance_country_id=:t and ap.point_id=:point and ap.is_current=true
            order by ap.revision_no desc limit 1
            """).setParameter("t", r.tenant()).setParameter("point", pointId));
        if (rows.isEmpty()) throw ClientApiException.notFound();
        Object[] x = rows.getFirst();
        UUID packageId = Rows.uuid(x[0]);

        List<Anchor> anchors = new ArrayList<>();
        for (Object[] a : ClientSql.rows(em.createNativeQuery("""
            select po.id, po.name, pc.ats_location_x, pc.ats_location_y
            from post po join post_operational_config pc on pc.post_id=po.id and pc.instance_country_id=po.instance_country_id
            where po.instance_country_id=:t and po.point_id=:point and pc.ats_location_x is not null and pc.ats_location_y is not null
              and (pc.ats_package_id is null or pc.ats_package_id=:package)
            order by po.code, po.id
            """).setParameter("t", r.tenant()).setParameter("point", pointId).setParameter("package", packageId))) {
            Double ax = Rows.unit(a[2]), ay = Rows.unit(a[3]);
            if (ax != null && ay != null) anchors.add(new Anchor(Rows.uuid(a[0]), Rows.str(a[1]), ax, ay));
        }

        Map<UUID, PatrolRoute> routes = new LinkedHashMap<>();
        for (Object[] c : ClientSql.rows(em.createNativeQuery("""
            select pd.id, pd.name, pc.id, pc.sequence_no, pc.name, pc.ats_x, pc.ats_y
            from patrol_definition pd
            join patrol_checkpoint pc on pc.patrol_definition_id=pd.id and pc.instance_country_id=pd.instance_country_id
            where pd.instance_country_id=:t and pd.point_id=:point and pd.status='ACTIVO'
              and pc.ats_x is not null and pc.ats_y is not null and (pc.ats_package_id is null or pc.ats_package_id=:package)
            order by pd.name, pd.id, pc.sequence_no, pc.id
            """).setParameter("t", r.tenant()).setParameter("point", pointId).setParameter("package", packageId))) {
            Double cx = Rows.unit(c[5]), cy = Rows.unit(c[6]);
            if (cx == null || cy == null) continue;
            PatrolRoute route = routes.computeIfAbsent(Rows.uuid(c[0]), id -> new PatrolRoute(id, Rows.str(c[1]), new ArrayList<>()));
            route.checkpoints().add(new RouteCheckpoint(Rows.uuid(c[2]), Rows.intOr(c[3], route.checkpoints().size() + 1), Rows.text(c[4]), cx, cy));
        }

        Instant expires = Instant.ofEpochSecond(r.now().plus(maxPlanTtl()).getEpochSecond());
        String url = signer.url(ClientMediaSigner.SITE_PLAN, packageId, r.subject(), expires);
        Layers layers = new Layers(List.of(), anchors, new ArrayList<>(routes.values()), List.of(), List.of(), List.of(), List.of(), List.of());
        return new SitePlan(pointId, packageId, Rows.intOr(x[1], 0), Rows.text(x[2]), Rows.text(x[3]), Rows.integer(x[4]),
            Rows.integer(x[5]), Rows.text(x[6]), url, Rows.text(x[7]), expires, Rows.instant(x[8]), null, layers);
    }
}
