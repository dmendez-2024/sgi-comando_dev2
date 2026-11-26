package com.cajamarca.sgi.comando.operator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;

import java.util.*;

/**
 * Filas de Bitácora tal como las muestra SGI Comando: la misma consulta y el mismo armado para el listado del Agente y
 * para la página de la pantalla de Bitácora. El armado (campos dinámicos, etiquetas y línea de tiempo) es lo costoso, por
 * eso la página lo hace solo para las filas que va a mostrar.
 */
final class LogbookRecordViews {
    private LogbookRecordViews() {}

    /** Columnas de {@link #toItems}; el orden importa. */
    static final String SELECT = """
          select r.id,p.object_type,a.name,r.field_values_json,r.captured_at,r.status,r.comments,r.employee_id,e.full_name,
                 pt.client_name,pt.city,pt.name,po.name,c.code,c.name,pt.company_id,lp.code,lp.name,r.protocol_version,r.username,
                 r.exited_at,coalesce(exit_employee.full_name,r.exited_by_username),a.id,lp.application_type,r.evidence_refs_json,r.vehicle_id
          """;
    /** Tablas de una fila de Bitácora; quien llama agrega el alcance, las fechas y el orden. */
    static final String FROM = """
          from operator_logbook_record r
          join logbook_protocol lp on lp.id=r.protocol_id and lp.instance_country_id=r.instance_country_id
          join logbook_accreditation a on a.id=r.accreditation_id and a.instance_country_id=r.instance_country_id
          join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
          join point pt on pt.id=r.point_id and pt.instance_country_id=r.instance_country_id
          left join company c on c.id=pt.company_id and c.instance_country_id=r.instance_country_id
          left join employee_operational_snapshot e on e.employee_id=r.employee_id and e.instance_country_id=r.instance_country_id
          left join employee_operational_snapshot exit_employee on exit_employee.employee_id=r.exited_by_employee_id and exit_employee.instance_country_id=r.instance_country_id
          join logbook_protocol p on p.id=r.protocol_id and p.instance_country_id=r.instance_country_id
          where r.instance_country_id=:tenant
          """;

    /** Nombres de campo y etiquetas de opciones de las acreditaciones indicadas (todas si {@code accreditations} es null). */
    record FieldLabels(Map<String, String> names, Map<String, String> selections) {}

    static FieldLabels labels(EntityManager em, ObjectMapper mapper, UUID tenant, Collection<UUID> accreditations) {
        Map<String, String> names = new HashMap<>(), selections = new HashMap<>();
        if (accreditations != null && accreditations.isEmpty()) return new FieldLabels(names, selections);
        var query = em.createNativeQuery("""
          select accreditation_id,id,name,options_json from logbook_protocol_field
          where instance_country_id=:tenant""" + (accreditations == null ? "" : " and accreditation_id in (:accreditations)")
            + " order by accreditation_id,section,sort_order").setParameter("tenant", tenant);
        if (accreditations != null) query.setParameter("accreditations", accreditations);
        @SuppressWarnings("unchecked") List<Object[]> fields = query.getResultList();
        for (Object[] field : fields) {
            String key = field[0].toString() + ":" + field[1].toString();
            names.put(key, field[2].toString());
            try {
                for (JsonNode option : mapper.readTree(field[3] == null ? "[]" : field[3].toString()))
                    selections.put(key + ":" + option.path("code").asText(), option.path("label").asText());
            } catch (Exception ignored) {}
        }
        return new FieldLabels(names, selections);
    }

    static ArrayNode toItems(ObjectMapper mapper, List<Object[]> rows, FieldLabels labels) {
        ArrayNode result = mapper.createArrayNode();
        for (Object[] row : rows) {
            JsonNode fieldValues; try { fieldValues = mapper.readTree(row[3].toString()); } catch (Exception ex) { fieldValues = mapper.createObjectNode(); }
            String identifier = ""; Iterator<JsonNode> values = fieldValues.elements();
            while (values.hasNext() && identifier.isBlank()) { String value = values.next().asText(""); identifier = value.contains("|") ? value.substring(value.indexOf('|') + 1) : value; }
            String objectType = row[1].toString().toUpperCase(Locale.ROOT); String type = "VHL".equals(objectType) ? "VEHICLE" : "CONT".equals(objectType) ? "CONTAINER" : "PERSON";
            String recordStatus = row.length > 27 ? row[27].toString()
                : "INSIDE".equals(row[5].toString()) ? "REGISTERED" : "EXITED".equals(row[5].toString()) ? "RELEASED" : row[5].toString();
            String eventAt = (row.length > 26 ? row[26] : row[4]).toString();
            ObjectNode item = result.addObject().put("id", row[0].toString()).put("type", type).put("identifier", identifier)
                .put("label", row[2].toString() + (identifier.isBlank() ? "" : " · " + identifier)).put("client", row[9] == null ? "—" : row[9].toString())
                .put("company", row[14] == null ? "—" : row[14].toString()).put("companyCode", row[13] == null ? "" : row[13].toString())
                .put("city", row[10] == null ? "—" : row[10].toString()).put("point", row[11].toString() + " · " + row[12].toString())
                .put("region", "").put("zone", "").put("status", recordStatus).put("at", eventAt)
                .put("detailTag", row[2].toString()).put("subtitle", identifier).put("submittedBy", row[8] == null ? row[19].toString() : row[8].toString())
                .put("protocolCode", row[16].toString()).put("protocolName", row[17].toString()).put("protocolVersion", ((Number) row[18]).intValue())
                .put("comments", row[6] == null ? "" : row[6].toString()).put("applicationType", row[23].toString());
            item.set("fieldValues", fieldValues);
            if (row[25] != null) item.put("vehicleId", row[25].toString());
            // Campos de evidencia declarados: cada uno lleva una foto del agente, que Comando lista aparte.
            try { item.put("photoCount", row[24] == null ? 0 : mapper.readTree(row[24].toString()).size()); } catch (Exception ex) { item.put("photoCount", 0); }
            ArrayNode dynamicFields = item.putArray("dynamicFields");
            Iterator<Map.Entry<String, JsonNode>> valueEntries = fieldValues.fields();
            while (valueEntries.hasNext()) {
                Map.Entry<String, JsonNode> valueEntry = valueEntries.next();
                String fieldKey = row[22].toString() + ":" + valueEntry.getKey(), rawValue = valueEntry.getValue().asText("");
                int separator = rawValue.indexOf('|');
                String displayValue = separator > 0 && labels.selections().containsKey(fieldKey + ":" + rawValue.substring(0, separator))
                    ? labels.selections().get(fieldKey + ":" + rawValue.substring(0, separator)) + " · " + rawValue.substring(separator + 1)
                    : labels.selections().getOrDefault(fieldKey + ":" + rawValue, rawValue);
                dynamicFields.addObject().put("fieldId", valueEntry.getKey())
                    .put("name", labels.names().getOrDefault(fieldKey, "Campo configurado"))
                    .put("value", displayValue);
            }
            ArrayNode timeline = item.putArray("timeline");
            if (row[20] != null) timeline.addObject().put("id", "exit").put("at", row[20].toString()).put("title", "Salida registrada por " + auditActor(row[21])).put("place", row[11].toString() + " · " + row[12].toString());
            timeline.addObject().put("id", "entry").put("at", row[4].toString()).put("title", "Ingreso registrado por " + auditActor(row[8] == null ? row[19] : row[8])).put("place", row[11].toString() + " · " + row[12].toString());
        }
        return result;
    }

    static String auditActor(Object value) {
        if (value == null || value.toString().isBlank()) return "Agente de seguridad";
        String actor = value.toString().trim();
        try { UUID.fromString(actor); return "Agente de seguridad"; } catch (IllegalArgumentException ignored) {}
        if ("agente".equalsIgnoreCase(actor)) return "Usuario demo Agente";
        if ("supervisor".equalsIgnoreCase(actor)) return "Usuario demo Supervisor";
        return actor;
    }
}
