package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.cajamarca.sgi.comando.storage.Digests;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.ServiceUnavailableException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Canonical material photo URLs use a photo UUID; storage paths remain internal. */
@ApplicationScoped
public class InventoryEvidenceUrls {
    public static final String PHOTO_PATH="/api/v1/integration/rrmm/materials/";
    @ConfigProperty(name="sgi.evidence.public-base-url") Optional<String> publicBaseUrl;
    @ConfigProperty(name="sgi.evidence.frontend-base") Optional<String> frontendBase=Optional.empty();
    @ConfigProperty(name="sgi.interconnections.environment") String environment;
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject StorageService storage;
    @Inject ObjectMapper mapper;

    @jakarta.annotation.PostConstruct
    void urlByEnvironment() {
        publicBaseUrl=resolveBase(publicBaseUrl,frontendBase);
        if (publicBaseUrl.isEmpty() && environment!=null && !environment.isBlank())
            publicBaseUrl=org.eclipse.microprofile.config.ConfigProvider.getConfig().getOptionalValue(
                "sgi.evidence.public-base-url."+environment.trim().toUpperCase(Locale.ROOT),String.class)
                .map(String::trim).filter(v -> !v.isBlank()).map(InventoryEvidenceUrls::normalizeBase);
    }

    static Optional<String> resolveBase(Optional<String> explicit,Optional<String> frontend) {
        Optional<String> override=explicit.map(String::trim).filter(v -> !v.isEmpty());
        if (override.isPresent()) return override.map(InventoryEvidenceUrls::normalizeBase);
        return frontend.map(String::trim).filter(v -> !v.isEmpty()).map(prefix -> {
            if (!prefix.startsWith("/") || prefix.startsWith("//") || prefix.contains("//"))
                throw new IllegalArgumentException("SGI_FRONTEND_BASE debe ser un prefijo como /dev.comando/ o /comando/");
            for (String segment:prefix.substring(1).split("/"))
                if (!segment.isEmpty() && (!segment.matches("[A-Za-z0-9._-]+") || Set.of(".","..").contains(segment)))
                    throw new IllegalArgumentException("SGI_FRONTEND_BASE contiene un segmento inválido");
            return normalizeBase("https://apps.cajamarca.ec"+prefix);
        });
    }

    /** Base pública HTTPS de Comando ya resuelta (vacía si no está configurada). La usa también la API del CCC (clientapi). */
    public Optional<String> publicBase() {
        return publicBaseUrl;
    }

    public void assign(EvidenceObject evidence) {
        if ("INVENTORY_ASSET".equals(evidence.targetType))
            evidence.photoUrl=forEvidence(evidence.id);
    }

    public String forEvidence(UUID photoId) {
        String base=publicBaseUrl.orElse("").trim();
        if (base.isEmpty()) throw new ServiceUnavailableException("Configura SGI_FRONTEND_BASE o SGI_EVIDENCE_PUBLIC_BASE_URL para guardar la URL de la foto del material");
        return compose(base,photoId);
    }

    public static boolean validKey(String key) {
        return key!=null && key.matches("evidence/\\d{4}/(?:0[1-9]|1[0-2])/[0-9a-fA-F-]{36}/[0-9a-fA-F-]{36}\\.(?:jpg|png|webp)");
    }

    private static String normalizeBase(String base) {
        base=base.trim();
        URI uri=URI.create(base);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
                || uri.getQuery()!=null || uri.getFragment()!=null)
            throw new IllegalArgumentException("Base pública HTTPS de foto de material inválida");
        return base.replaceAll("/+$","");
    }

    static String compose(String base,UUID photoId) {
        if (photoId==null) throw new IllegalArgumentException("ID de foto de material inválido");
        return normalizeBase(base)+PHOTO_PATH+photoId+"/photo";
    }

    /** The caller has already validated the evidence belongs to this relief and asset. */
    public String ensure(UUID evidenceId) {
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select object_key,photo_url from evidence_object where id=:id and instance_country_id=:t
              and target_type='INVENTORY_ASSET' and status in ('STORED','ATTACHED')
              and content_type in ('image/jpeg','image/png','image/webp')
            """).setParameter("id",evidenceId).setParameter("t",tenant.instanceCountryId()).getResultList();
        if (rows.isEmpty()) throw new NotFoundException("Foto de material no disponible");
        Object[] row=rows.getFirst();
        String url=forEvidence(evidenceId);
        if (url.equals(row[1])) return url;
        em.createNativeQuery("update evidence_object set photo_url=:url where id=:id and instance_country_id=:t")
            .setParameter("url",url).setParameter("id",evidenceId).setParameter("t",tenant.instanceCountryId()).executeUpdate();
        return url;
    }

    /** Copy saved URLs to the complete local report, including GOOD assets and reports never sent to RRMM. */
    public boolean copyToReport(UUID reportId,Map<String,Object> payload) {
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select i.asset_id,e.photo_url from inventory_report_item i
            join inventory_report r on r.id=i.report_id and r.instance_country_id=i.instance_country_id
            join inventory_report_item_evidence link on link.report_item_id=i.id
            join evidence_object e on e.id=link.evidence_id and e.instance_country_id=i.instance_country_id
              and e.event_id=r.relief_event_id and e.assignment_id=r.assignment_id
              and e.target_type='INVENTORY_ASSET' and e.target_id=i.asset_id and e.username=r.username
            where i.report_id=:report and i.instance_country_id=:t and e.photo_url is not null
              and e.status in ('STORED','ATTACHED') and e.content_type in ('image/jpeg','image/png','image/webp')
            order by link.sort_order,e.id
            """).setParameter("report",reportId).setParameter("t",tenant.instanceCountryId()).getResultList();
        Map<String,String> urls=new HashMap<>();
        for (Object[] row:rows) urls.putIfAbsent(row[0].toString(),row[1].toString());
        ObjectNode root=mapper.valueToTree(payload); boolean changed=false;
        for (var item:root.path("items")) {
            String url=urls.get(item.path("assetId").asText());
            if (url!=null && !url.equals(item.path("photoUrl").asText())) {
                ((ObjectNode)item).put("photoUrl",url); changed=true;
            }
        }
        if (changed) payload.put("items",mapper.convertValue(root.path("items"),List.class));
        return changed;
    }

    @Scheduled(every="60s",delayed="5s",concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    void populateMissingUrls() throws Exception {
        if (publicBaseUrl.isEmpty()) return;
        String urlPrefix=normalizeBase(publicBaseUrl.get())+PHOTO_PATH;
        @SuppressWarnings("unchecked") List<Object[]> photos=em.createNativeQuery("""
            select id,object_key from evidence_object where instance_country_id=:t and target_type='INVENTORY_ASSET'
              and photo_url is distinct from (:prefix || id::text || '/photo')
              and status in ('STORED','ATTACHED')
              and content_type in ('image/jpeg','image/png','image/webp') order by received_at,id limit 200 for update skip locked
            """).setParameter("t",tenant.instanceCountryId()).setParameter("prefix",urlPrefix).getResultList();
        for (Object[] photo:photos) em.createNativeQuery("update evidence_object set photo_url=:url where id=:id")
            .setParameter("url",forEvidence(UUID.fromString(photo[0].toString()))).setParameter("id",photo[0]).executeUpdate();
        // No delivery-status filter: FAILED, DELIVERED, NOT_REQUIRED and PENDING reports all retain their photo URLs.
        @SuppressWarnings("unchecked") List<Object[]> reports=em.createNativeQuery("""
            select r.id,r.payload_json from inventory_report r where r.instance_country_id=:t and exists (
              select 1 from inventory_report_item i
              join inventory_report_item_evidence link on link.report_item_id=i.id
              join evidence_object e on e.id=link.evidence_id and e.instance_country_id=r.instance_country_id
                and e.event_id=r.relief_event_id and e.assignment_id=r.assignment_id
                and e.target_type='INVENTORY_ASSET' and e.target_id=i.asset_id and e.username=r.username
              cross join lateral jsonb_array_elements(r.payload_json::jsonb->'items') item
              where i.report_id=r.id and i.instance_country_id=r.instance_country_id and e.photo_url is not null
                and e.status in ('STORED','ATTACHED') and e.content_type in ('image/jpeg','image/png','image/webp')
                and item->>'assetId'=i.asset_id::text and (item->>'photoUrl') is distinct from e.photo_url
                and not exists (
                  select 1 from inventory_report_item_evidence earlier
                  join evidence_object first_photo on first_photo.id=earlier.evidence_id
                    and first_photo.instance_country_id=r.instance_country_id
                    and first_photo.event_id=r.relief_event_id and first_photo.assignment_id=r.assignment_id
                    and first_photo.target_type='INVENTORY_ASSET' and first_photo.target_id=i.asset_id
                    and first_photo.username=r.username
                  where earlier.report_item_id=i.id and first_photo.photo_url is not null
                    and first_photo.status in ('STORED','ATTACHED')
                    and first_photo.content_type in ('image/jpeg','image/png','image/webp')
                    and (earlier.sort_order,first_photo.id)<(link.sort_order,e.id)
                )
            ) order by r.created_at,r.id limit 100 for update skip locked
            """).setParameter("t",tenant.instanceCountryId()).getResultList();
        for (Object[] report:reports) {
            UUID id=UUID.fromString(report[0].toString());
            @SuppressWarnings("unchecked") Map<String,Object> payload=mapper.readValue(report[1].toString(),Map.class);
            if (copyToReport(id,payload)) {
                String json=mapper.writeValueAsString(payload);
                em.createNativeQuery("update inventory_report set payload_json=:payload,payload_hash=:hash,updated_at=current_timestamp where id=:id")
                    .setParameter("payload",json).setParameter("hash",Digests.sha256Hex(json.getBytes(StandardCharsets.UTF_8)))
                    .setParameter("id",id).executeUpdate();
            }
        }
    }

    public record Photo(byte[] bytes,String contentType) {}
    public Photo read(UUID photoId) {
        if (photoId==null) throw new NotFoundException();
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select bucket,object_key,content_type from evidence_object where instance_country_id=:t and id=:id
              and target_type='INVENTORY_ASSET' and status in ('STORED','ATTACHED')
              and content_type in ('image/jpeg','image/png','image/webp')
            """).setParameter("t",tenant.instanceCountryId()).setParameter("id",photoId).setMaxResults(1).getResultList();
        if (rows.isEmpty()) throw new NotFoundException();
        Object[] row=rows.getFirst();
        return new Photo(storage.read(row[0].toString(),row[1].toString()),row[2].toString());
    }

    public Photo read(String key) {
        if (!validKey(key)) throw new NotFoundException();
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select bucket,object_key,content_type from evidence_object where instance_country_id=:t and object_key=:key
              and target_type='INVENTORY_ASSET' and photo_url is not null and status in ('STORED','ATTACHED')
              and content_type in ('image/jpeg','image/png','image/webp')
            """).setParameter("t",tenant.instanceCountryId()).setParameter("key",key).setMaxResults(1).getResultList();
        if (rows.isEmpty()) throw new NotFoundException();
        Object[] row=rows.getFirst();
        return new Photo(storage.read(row[0].toString(),row[1].toString()),row[2].toString());
    }
}
