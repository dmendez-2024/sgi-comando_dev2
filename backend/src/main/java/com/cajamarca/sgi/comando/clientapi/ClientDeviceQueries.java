package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import com.cajamarca.sgi.comando.secelec.CameraBrand;
import com.cajamarca.sgi.comando.secelec.SecElecComponent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.*;

/**
 * IF06: componentes de seguridad electrónica del alcance ({@code secelec_component}), por familia y código.
 * Las consultas solo leen columnas publicables: nunca {@code ip}, {@code port}, {@code username},
 * {@code password_cipher}, {@code stream_url}, {@code rtsp_path} ni {@code observations} (contrato, regla 4).
 *
 * <p>También elige las cámaras de IF07: VIDEO, ACTIVE, con streaming activo y datos de conexión (Comando no puede
 * abrir el video de una cámara sin ellos). La firma de la URL la hace {@link ClientVideoQueries} fuera de la
 * transacción, porque habla con MediaMTX.</p>
 */
@ApplicationScoped
public class ClientDeviceQueries {
    static final Set<String> FAMILIES = Set.of("PERIMETER", "ACCESS_CONTROL", "VIDEO", "INTRUSION", "LIGHTING", "FIRE");

    /** Cámara que IF07 puede abrir (se evalúa en SQL, sin leer los datos de conexión). */
    static final String STREAMABLE = """
        (c.family='VIDEO' and c.status='ACTIVE' and coalesce(c.streaming_enabled,true)
         and c.ip is not null and c.port is not null and c.username is not null and c.password_cipher is not null)""";

    @Inject EntityManager em;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;

    private static final String FROM = """
        from secelec_component c
        join point pt on pt.id=c.point_id and pt.instance_country_id=c.instance_country_id
        """ + ClientSql.POINT_CLIENT;

    @Transactional
    public SecurityComponentPage components(ClientRequest r, UUID pointId, String family, ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        if (r.scope().empty()) return new SecurityComponentPage(paging.page(), paging.size(), 0, null, List.of());
        StringBuilder where = new StringBuilder(" where c.instance_country_id=:t and ").append(r.scope().points("pt"));
        if (pointId != null) where.append(" and pt.id=:point");
        if (family != null) where.append(" and c.family=:family");
        long total = ClientSql.count(bind(em.createNativeQuery("select count(*) " + FROM + where), r, pointId, family));
        List<Object[]> rows = ClientSql.rows(bind(em.createNativeQuery("""
            select c.id, pt.id, cl.id, c.code, c.name, c.family, c.component_type, c.camera_brand, c.brand_model, c.location,
                   c.coverage, c.status, c.latitude, c.longitude,
            """ + STREAMABLE + " as streamable " + FROM + where + " order by c.family, c.code, pt.code, c.id"), r, pointId, family)
            .setFirstResult(paging.offset()).setMaxResults(paging.size()));
        List<SecurityComponent> items = new ArrayList<>();
        for (Object[] x : rows) {
            String fam = Rows.str(x[5]), type = Rows.str(x[6]);
            Double lat = Rows.dbl(x[12]), lng = Rows.dbl(x[13]);
            items.add(new SecurityComponent(Rows.uuid(x[0]), Rows.uuid(x[1]), Rows.uuid(x[2]), Rows.str(x[3]), Rows.str(x[4]), fam,
                type, "VIDEO".equals(fam) ? cameraKind(type) : null, brand(Rows.text(x[8]), Rows.str(x[7])), Rows.text(x[9]),
                Rows.text(x[10]), Rows.str(x[11]), new Connectivity("UNKNOWN", null, null),
                lat == null || lng == null ? null : new GeoPosition(lat, lng), null, Rows.bool(x[14]), null, null, null, null, null));
        }
        return new SecurityComponentPage(paging.page(), paging.size(), total, null, items);
    }

    private static Query bind(Query q, ClientRequest r, UUID pointId, String family) {
        ClientSql.scoped(q, r);
        if (pointId != null) q.setParameter("point", pointId);
        if (family != null) q.setParameter("family", family);
        return q;
    }

    /** PTZ y térmica según el tipo registrado ("Cámara PTZ", "Cámara térmica"); el resto, fija. */
    static String cameraKind(String componentType) {
        String t = componentType == null ? "" : java.text.Normalizer.normalize(componentType, java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        if (t.contains("ptz") || t.contains("domo movil")) return "PTZ";
        if (t.contains("termic") || t.contains("thermal")) return "THERMAL";
        return "FIXED";
    }

    /** {@code brand_model} si está; si no, la marca de la cámara ("Otra" no dice nada y sale null). */
    static String brand(String brandModel, String cameraBrand) {
        if (brandModel != null) return brandModel;
        if (cameraBrand == null) return null;
        try {
            CameraBrand b = CameraBrand.valueOf(cameraBrand);
            return b == CameraBrand.OTHER ? null : b.label;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---------- IF07: cámaras candidatas ----------
    record VideoCandidates(long total, List<SecElecComponent> cameras) {}

    /**
     * Cámaras de la página para IF07. Un {@code pointId} o {@code componentId} que no existe o no está en el alcance
     * responde 404; una cámara visible que no se puede abrir (inactiva, sin streaming) da una página vacía.
     * Las entidades salen desconectadas: VideoGateway solo lee sus campos.
     */
    @Transactional
    VideoCandidates videoCandidates(ClientRequest r, UUID pointId, UUID componentId, ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        if (componentId != null) {
            if (r.scope().empty()) throw ClientApiException.notFound();
            Query q = ClientSql.scoped(em.createNativeQuery("select 1 " + FROM
                + " where c.instance_country_id=:t and c.id=:component and c.family='VIDEO' and " + r.scope().points("pt")
                + (pointId != null ? " and pt.id=:point" : "")), r).setParameter("component", componentId).setMaxResults(1);
            if (pointId != null) q.setParameter("point", pointId);
            if (q.getResultList().isEmpty()) throw ClientApiException.notFound();
        }
        if (r.scope().empty()) return new VideoCandidates(0, List.of());
        StringBuilder where = new StringBuilder(" where c.instance_country_id=:t and ").append(STREAMABLE)
            .append(" and ").append(r.scope().points("pt"));
        if (pointId != null) where.append(" and pt.id=:point");
        if (componentId != null) where.append(" and c.id=:component");
        Query count = bind(em.createNativeQuery("select count(*) " + FROM + where), r, pointId, null);
        Query page = bind(em.createNativeQuery("select c.id " + FROM + where + " order by pt.code, c.code, c.id"), r, pointId, null);
        if (componentId != null) { count.setParameter("component", componentId); page.setParameter("component", componentId); }
        long total = ClientSql.count(count);
        List<UUID> ids = new ArrayList<>();
        for (Object id : page.setFirstResult(paging.offset()).setMaxResults(paging.size()).getResultList()) ids.add(Rows.uuid(id));
        if (ids.isEmpty()) return new VideoCandidates(total, List.of());
        Map<UUID, SecElecComponent> byId = new HashMap<>();
        for (SecElecComponent c : em.createQuery("from SecElecComponent c where c.instanceCountryId=:t and c.id in :ids",
                SecElecComponent.class).setParameter("t", r.tenant()).setParameter("ids", ids).getResultList()) {
            em.detach(c);
            byId.put(c.id, c);
        }
        List<SecElecComponent> ordered = new ArrayList<>();
        for (UUID id : ids) if (byId.containsKey(id)) ordered.add(byId.get(id));
        return new VideoCandidates(total, ordered);
    }
}
