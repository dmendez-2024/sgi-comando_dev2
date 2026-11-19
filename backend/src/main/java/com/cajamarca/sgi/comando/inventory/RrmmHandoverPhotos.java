package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.NotFoundException;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

/** Revocable capability URLs: one token grants only the photo attached to one inventory report item. */
@ApplicationScoped
public class RrmmHandoverPhotos {
    static final String PATH = "/api/v1/integration/rrmm/handovers/photos/";
    private static final SecureRandom RANDOM = new SecureRandom();
    @ConfigProperty(name="sgi.rrmm.handover-photo-base-url") Optional<String> publicBaseUrl;
    @ConfigProperty(name="sgi.interconnections.environment") String environment;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject TenantContext tenant;
    @Inject StorageService storage;

    @jakarta.annotation.PostConstruct
    void urlByEnvironment() {
        if (publicBaseUrl.filter(v -> !v.isBlank()).isPresent()) return;
        publicBaseUrl = org.eclipse.microprofile.config.ConfigProvider.getConfig().getOptionalValue(
            "sgi.rrmm.handover-photo-base-url." + environment.trim().toUpperCase(Locale.ROOT),String.class)
            .map(String::trim).filter(v -> !v.isBlank());
    }

    /** Called with the report row locked. Persist the returned payload before any outbound request. */
    public boolean enrich(UUID reportId, Map<String,Object> payload) {
        String base = publicBaseUrl.orElse("").trim();
        if (base.isEmpty()) return false;
        ObjectNode root = mapper.valueToTree(payload);
        boolean changed = false;
        for (var item : root.path("items")) {
            if (!RrmmHandoverPolicy.hasNovelty(item.path("condition").asText())) continue;
            if (item.hasNonNull("photoUrl")) continue;
            @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery("""
                select i.id,e.id from inventory_report_item i
                join inventory_report r on r.id=i.report_id and r.instance_country_id=i.instance_country_id
                join inventory_report_item_evidence link on link.report_item_id=i.id
                join evidence_object e on e.id=link.evidence_id and e.instance_country_id=i.instance_country_id
                  and e.event_id=r.relief_event_id and e.assignment_id=r.assignment_id
                  and e.target_type='INVENTORY_ASSET' and e.target_id=i.asset_id and e.username=r.username
                where i.report_id=:report and i.asset_id=:asset and i.instance_country_id=:t
                  and e.status in ('STORED','ATTACHED') and e.content_type in ('image/jpeg','image/png','image/webp')
                order by link.sort_order,e.id
                """).setParameter("report",reportId).setParameter("asset",UUID.fromString(item.path("assetId").asText()))
                .setParameter("t",tenant.instanceCountryId()).setMaxResults(1).getResultList();
            if (rows.isEmpty()) continue;
            UUID id = UUID.fromString(rows.getFirst()[0].toString());
            String token = newToken();
            String url = photoUrl(base,id,token);
            em.createNativeQuery("update inventory_report_item set rrmm_photo_token_hash=:hash,rrmm_photo_evidence_id=:evidence where id=:id")
                .setParameter("hash",hash(token)).setParameter("evidence",UUID.fromString(rows.getFirst()[1].toString()))
                .setParameter("id",id).executeUpdate();
            ((ObjectNode)item).put("photoUrl",url);
            changed = true;
        }
        if (changed) payload.put("items",mapper.convertValue(root.path("items"),List.class));
        return changed;
    }

    public record Photo(byte[] bytes, String contentType) {}

    public Photo read(UUID reportItemId, String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw new NotFoundException();
        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery("""
            select e.bucket,e.object_key,e.content_type from inventory_report_item i
            join inventory_report r on r.id=i.report_id and r.instance_country_id=i.instance_country_id
            join inventory_report_item_evidence link on link.report_item_id=i.id and link.evidence_id=i.rrmm_photo_evidence_id
            join evidence_object e on e.id=link.evidence_id and e.instance_country_id=i.instance_country_id
              and e.event_id=r.relief_event_id and e.assignment_id=r.assignment_id
              and e.target_type='INVENTORY_ASSET' and e.target_id=i.asset_id and e.username=r.username
            where i.id=:id and i.instance_country_id=:t and i.rrmm_photo_token_hash=:hash
              and e.status in ('STORED','ATTACHED') and e.content_type in ('image/jpeg','image/png','image/webp')
            """).setParameter("id",reportItemId).setParameter("t",tenant.instanceCountryId())
            .setParameter("hash",hash(token)).setMaxResults(1).getResultList();
        if (rows.isEmpty()) throw new NotFoundException();
        Object[] row = rows.getFirst();
        return new Photo(storage.read(row[0].toString(),row[1].toString()),row[2].toString());
    }

    static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String photoUrl(String base, UUID id, String token) {
        URI uri = URI.create(base);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
                || uri.getQuery()!=null || uri.getFragment()!=null)
            throw new IllegalArgumentException("La URL pública de fotos RRMM debe ser HTTPS, sin credenciales, query ni fragmento");
        return base.replaceAll("/+$","") + PATH + id + "?token=" + token;
    }
}
