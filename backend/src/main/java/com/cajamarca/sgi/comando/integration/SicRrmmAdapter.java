package com.cajamarca.sgi.comando.integration;

import com.cajamarca.sgi.comando.interconnections.*;
import com.cajamarca.sgi.comando.inventory.RrmmHandoverPolicy;
import com.cajamarca.sgi.comando.inventory.InventoryEvidenceUrls;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Adaptador de inventario. La URL y credencial efectiva siempre se resuelven en CORE. */
@ApplicationScoped
public class SicRrmmAdapter implements ExternalPorts.SicRrmmPort {
    private static final String EXPECTED_INTERFACE = "SGI_COM_SIC_RRMM_0001_IF01";
    private static final String REPORT_INTERFACE = "SGI_COM_SIC_RRMM_0002_IF01";

    @Inject GenericInterconnectionExecutor executor;
    @Inject ObjectMapper mapper;

    @Override
    public List<Map<String,Object>> expectedAssets(UUID instanceCountryId, String postReference) {
        if (postReference == null || postReference.isBlank())
            throw new InterconnectionException("RRMM_POST_REFERENCE_MISSING", "El Puesto no tiene una referencia para consultar SIC:RRMM.");
        IntegrationRequest request = new IntegrationRequest();
        request.pathParams.put("idPuesto", postReference.trim());
        request.queryParams.put("holderType", "POSITION");
        request.queryParams.put("holderReference", postReference.trim());
        IntegrationResult result = executor.execute(InterconnectionIds.RRMM_EXPECTED_ASSETS, EXPECTED_INTERFACE, request);
        if (!result.successful()) throw new InterconnectionException("RRMM_EXPECTED_ASSETS_HTTP_" + result.statusCode,
            "SIC:RRMM respondió HTTP " + result.statusCode + " al consultar los activos del Puesto.");
        return parseHoldings(result.body, postReference.trim());
    }

    @Override
    public JsonNode assetControlPage(Map<String,String> query) {
        IntegrationRequest request = new IntegrationRequest();
        if (query != null) query.forEach((key, value) -> { if (value != null && !value.isBlank()) request.queryParams.put(key, value); });
        IntegrationResult result = executor.execute(InterconnectionIds.RRMM_ASSET_CONTROL_LIST, null, request);
        if (!result.successful()) throw new InterconnectionException("RRMM_ASSET_CONTROL_LIST_HTTP_" + result.statusCode,
            "SIC:RRMM respondió HTTP " + result.statusCode + " al consultar el Control de Activos.");
        try {
            JsonNode root = mapper.readTree(result.body);
            if (root == null || !root.path("items").isArray()) throw new IllegalArgumentException("items ausente");
            return root;
        } catch (Exception e) {
            throw new InterconnectionException("RRMM_INVALID_ASSET_CONTROL_LIST", "SIC:RRMM devolvió un listado de activos inválido.", e);
        }
    }

    @Override
    public Optional<JsonNode> assetControlDetail(UUID assetId) {
        IntegrationRequest request = new IntegrationRequest();
        // CORE registra la base del recurso; el id del activo va al final de la ruta.
        request.pathSuffix = assetId.toString();
        request.pathParams.put("assetId", assetId.toString());
        request.pathParams.put("id", assetId.toString());
        IntegrationResult result = executor.execute(InterconnectionIds.RRMM_ASSET_CONTROL_DETAIL, null, request);
        if (result.statusCode == 404) return Optional.empty();
        if (!result.successful()) throw new InterconnectionException("RRMM_ASSET_CONTROL_DETAIL_HTTP_" + result.statusCode,
            "SIC:RRMM respondió HTTP " + result.statusCode + " al consultar el activo.");
        try {
            JsonNode root = mapper.readTree(result.body);
            if (root == null || !root.path("control").isObject()) throw new IllegalArgumentException("control ausente");
            return Optional.of(root);
        } catch (Exception e) {
            throw new InterconnectionException("RRMM_INVALID_ASSET_CONTROL_DETAIL", "SIC:RRMM devolvió una ficha de activo inválida.", e);
        }
    }

    List<Map<String,Object>> parseHoldings(String body, String postReference) {
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode items = root == null ? null : root.path("items");
            if (items == null || !items.isArray()) throw new IllegalArgumentException("items ausente");
            List<Map<String,Object>> holdings = new ArrayList<>();
            Set<UUID> seen = new HashSet<>();
            for (JsonNode item : items) {
                String type = required(item, "recordType", 32);
                if (!Set.of("IDENTIFIED", "FUNGIBLE", "LOTTED").contains(type)) throw new IllegalArgumentException("recordType inválido");
                if (!"POSITION".equals(required(item, "holderType", 32)) ||
                    !postReference.equalsIgnoreCase(required(item, "holderReference", 120)))
                    throw new IllegalArgumentException("tenencia de otro Puesto");
                UUID recordId = uuid(item, "recordId", true);
                if (!seen.add(recordId)) throw new IllegalArgumentException("recordId duplicado");
                UUID productId = uuid(item, "productId", true);
                String code = "IDENTIFIED".equals(type) ? required(item, "assetCode", 100) : required(item, "productCode", 100);
                String description = required(item, "productName", 300);
                String status = required(item, "status", 32);
                if (!"ASSIGNED".equals(status) || item.path("quantity").decimalValue().signum() <= 0)
                    throw new IllegalArgumentException("tenencia sin asignación vigente");
                Map<String,Object> holding = new LinkedHashMap<>();
                holding.put("assetId", recordId);
                holding.put("productId", productId);
                holding.put("code", code);
                holding.put("description", description);
                holding.put("expectedCondition", "UNKNOWN");
                holding.put("assignmentStatus", status);
                holding.put("critical", false);
                holding.put("recordType", type);
                holding.put("quantity", item.path("quantity").decimalValue());
                holding.put("serialNumber", optional(item, "serialNumber", 120));
                holding.put("lotCode", optional(item, "lotCode", 120));
                holding.put("sourcePayload", item.toString());
                holdings.add(holding);
            }
            holdings.sort(Comparator.comparing(h -> h.get("assetId").toString()));
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Map<String,Object> holding : holdings) digest.update(holding.get("sourcePayload").toString().getBytes(StandardCharsets.UTF_8));
            String version = "RRMM-HOLDINGS-" + HexFormat.of().formatHex(digest.digest());
            for (Map<String,Object> holding : holdings) holding.put("sourceVersion", version);
            return holdings;
        } catch (Exception e) {
            throw new InterconnectionException("RRMM_INVALID_HOLDINGS", "SIC:RRMM devolvió tenencias inválidas para el Puesto.", e);
        }
    }

    @Override
    public Map<String,Object> reportObservedState(UUID instanceCountryId, UUID clientRequestId, Map<String,Object> report) {
        // Validate the whole report before sending; retrying after partial delivery reuses each eventUid.
        List<Map<String,Object>> handovers = handovers(clientRequestId, report);
        for (Map<String,Object> handover : handovers) {
            IntegrationRequest request = new IntegrationRequest();
            request.body = handover;
            request.idempotencyKey = handover.get("eventUid").toString();
            request.correlationId = Objects.toString(report.get("correlationId"), null);
            IntegrationResult result = executor.execute(InterconnectionIds.RRMM_STATE_REPORTS, REPORT_INTERFACE, request);
            if (!result.successful()) throw new InterconnectionException("RRMM_STATE_REPORT_HTTP_" + result.statusCode,
                "SIC:RRMM respondió HTTP " + result.statusCode + " al recibir el reporte del activo " + handover.get("assetCode") + ".");
            // The provider has not specified a response schema. HTTP 2xx acknowledges this asset.
        }
        return Map.of("accepted", true, "itemCount", handovers.size());
    }

    List<Map<String,Object>> handovers(UUID clientRequestId, Map<String,Object> report) {
        JsonNode root = mapper.valueToTree(report);
        String position = required(root, "positionReference", 120);
        String reportedAt = optional(root, "reportedAt", 100);
        if (reportedAt != null) java.time.OffsetDateTime.parse(reportedAt);
        JsonNode items = root.path("items");
        if (!items.isArray()) throw new IllegalArgumentException("items ausente");
        List<Map<String,Object>> out = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        for (JsonNode item : items) {
            String code = required(item, "code", 100);
            if (!codes.add(code)) throw new IllegalArgumentException("Código de activo duplicado: " + code);
            String condition = required(item, "condition", 32).toUpperCase(Locale.ROOT);
            String observation = optional(item, "observation", 2000);
            String reportedCondition = switch (condition) {
                case "GOOD" -> "GOOD";
                case "WITH_ISSUE" -> "OBSERVATION";
                case "DAMAGED" -> "DAMAGED";
                case "MISSING" -> "NOT_FOUND";
                case "REPLACED", "NOT_VERIFIED" -> "OBSERVATION";
                default -> throw new IllegalArgumentException("Condición de activo no soportada: " + condition);
            };
            if (!RrmmHandoverPolicy.hasNovelty(condition)) continue;
            if (Set.of("REPLACED", "NOT_VERIFIED").contains(condition)) {
                observation = "Estado SGI: " + condition + (observation == null ? "" : ". " + observation);
                // Preserve the full original observation in Comando; RRMM accepts at most 2000 characters.
                if (observation.length() > 2000) observation = observation.substring(0, 2000);
            }
            Map<String,Object> body = new LinkedHashMap<>();
            body.put("eventUid", UUID.nameUUIDFromBytes((clientRequestId + ":" + code).getBytes(StandardCharsets.UTF_8)).toString());
            body.put("assetCode", code);
            body.put("positionReference", position);
            body.put("reportedCondition", reportedCondition);
            if (observation != null) body.put("observation", observation);
            if (reportedAt != null) body.put("reportedAt", reportedAt);
            String reporter = optional(root, "reporterReference", 120);
            if (reporter == null) reporter = optional(root, "employeeId", 120);
            if (reporter != null) body.put("reporterReference", reporter);
            String name = optional(root, "reporterName", 180);
            if (name != null) body.put("reporterName", name);
            String photo = text(item, "photoObjectKey");
            if (photo != null && !photo.isBlank()) {
                if (!InventoryEvidenceUrls.validKey(photo))
                    throw new IllegalArgumentException("photoUrl debe contener el object_key de una foto de material");
                body.put("photoUrl", photo);
            } else if (text(item,"photoUrl") != null && !text(item,"photoUrl").isBlank()) {
                throw new IllegalArgumentException("Falta resolver el object_key de la foto del material antes de enviar a RRMM");
            }
            out.add(body);
        }
        return out;
    }

    private static JsonNode first(JsonNode node,String... names){if(node==null)return null;for(String name:names){JsonNode v=node.get(name);if(v!=null&&!v.isNull())return v;}return null;}
    private static String text(JsonNode node,String name){JsonNode v=node==null?null:node.get(name);return v==null||v.isNull()||v.isContainerNode()?null:v.asText().trim();}
    private static String optional(JsonNode node,String name,int max){String v=text(node,name);if(v==null||v.isBlank())return null;if(v.length()>max)throw new IllegalArgumentException(name+" excede el máximo");return v;}
    private static String required(JsonNode node,String name,int max){String v=optional(node,name,max);if(v==null)throw new IllegalArgumentException(name+" obligatorio");return v;}
    private static String value(JsonNode node,String name,String fallback){String v=text(node,name);return v==null||v.isBlank()?fallback:v;}
    private static UUID uuid(JsonNode node,String name,boolean required){String v=text(node,name);if((v==null||v.isBlank())&&!required)return null;try{return UUID.fromString(v);}catch(Exception e){throw new IllegalArgumentException(name+" inválido");}}
}
