package com.cajamarca.sgi.comando.operator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Filas de Bitácora tal como las muestra SGI Comando: la misma consulta y el mismo armado para el listado del Agente y
 * para la página de la pantalla de Bitácora. El armado (campos dinámicos, etiquetas y línea de tiempo) es lo costoso, por
 * eso la página lo hace solo para las filas que va a mostrar.
 */
final class LogbookRecordViews {
    private LogbookRecordViews() {}

    /** Columnas de {@link #toItems}; el orden importa. Quien agrega columnas (fecha y estado del evento) lo hace después de {@link #EXTRA}. */
    static final String SELECT = """
          select r.id,p.object_type,a.name,r.field_values_json,r.captured_at,r.status,r.comments,r.employee_id,e.full_name,
                 pt.client_name,pt.city,pt.name,po.name,c.code,c.name,pt.company_id,lp.code,lp.name,r.protocol_version,r.username,
                 r.exited_at,coalesce(exit_employee.full_name,r.exited_by_username),a.id,lp.application_type,r.evidence_refs_json,r.vehicle_id,
                 r.exit_field_values_json,coalesce(r.exit_accreditation_id,r.accreditation_id),r.late_exit,r.late_exit_reason,r.exit_comments
          """;
    /** Primera columna que agrega quien llama (fecha del evento y luego su estado). */
    static final int EXTRA = 31;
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

    /**
     * Nombres de campo y etiquetas de opciones de las acreditaciones indicadas (todas si {@code accreditations} es null).
     * {@code personNameFields}: por acreditación, los campos que guardan el nombre de la persona (nombres antes que
     * apellidos), para mostrar quién es y no solo la acreditación.
     */
    record FieldLabels(Map<String, String> names, Map<String, String> selections, Map<String, List<String>> personNameFields) {}

    /** «Nombres», «Apellidos», «Nombres y apellidos», «Primer apellido», «Nombre completo del visitante»…; no «Nombre de la empresa». */
    private static final Pattern PERSON_NAME_FIELD = Pattern.compile(
        "(primer |segundo )?(nombres?|apellidos?)( (y|e) (nombres?|apellidos?))?( completos?)?"
        + "( (de|del) (la )?(persona|visitante|visita|conductor|chofer|ciudadano|ingresante))?");

    /**
     * 1 si el campo es de nombres, 2 si es de apellidos, 0 si no guarda el nombre de la persona. «Persona en lista
     * autorizada» no cuenta: los guardias escriben ahí «Si», «Técnico en turno» o quién autorizó, no el nombre.
     */
    static int personNameKind(String fieldName) {
        String n = Normalizer.normalize(fieldName == null ? "" : fieldName, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim();
        if (!PERSON_NAME_FIELD.matcher(n).matches()) return 0;
        return n.replaceFirst("^(primer|segundo) ", "").startsWith("apellido") ? 2 : 1;
    }

    static FieldLabels labels(EntityManager em, ObjectMapper mapper, UUID tenant, Collection<UUID> accreditations) {
        Map<String, String> names = new HashMap<>(), selections = new HashMap<>();
        Map<String, List<String>> personNameFields = new HashMap<>();
        if (accreditations != null && accreditations.isEmpty()) return new FieldLabels(names, selections, personNameFields);
        var query = em.createNativeQuery("""
          select accreditation_id,id,name,options_json,field_type from logbook_protocol_field
          where instance_country_id=:tenant""" + (accreditations == null ? "" : " and accreditation_id in (:accreditations)")
            + " order by accreditation_id,section,sort_order").setParameter("tenant", tenant);
        if (accreditations != null) query.setParameter("accreditations", accreditations);
        @SuppressWarnings("unchecked") List<Object[]> fields = query.getResultList();
        for (Object[] field : fields) {
            String key = field[0].toString() + ":" + field[1].toString();
            names.put(key, field[2].toString());
            // Solo campos de texto: una imagen o una selección no es el nombre.
            if (!Set.of("IMAGEN", "SELECCION").contains(String.valueOf(field[4])) && personNameKind(field[2].toString()) > 0)
                personNameFields.computeIfAbsent(field[0].toString(), x -> new ArrayList<>()).add(field[1].toString());
            try {
                for (JsonNode option : mapper.readTree(field[3] == null ? "[]" : field[3].toString()))
                    selections.put(key + ":" + option.path("code").asText(), option.path("label").asText());
            } catch (Exception ignored) {}
        }
        // Nombres antes que apellidos; dentro de cada grupo, el orden del protocolo.
        personNameFields.forEach((accreditation, ids) ->
            ids.sort(Comparator.comparingInt(id -> personNameKind(names.get(accreditation + ":" + id)))));
        return new FieldLabels(names, selections, personNameFields);
    }

    static ArrayNode toItems(ObjectMapper mapper, List<Object[]> rows, FieldLabels labels) {
        ArrayNode result = mapper.createArrayNode();
        for (Object[] row : rows) {
            JsonNode fieldValues; try { fieldValues = mapper.readTree(row[3].toString()); } catch (Exception ex) { fieldValues = mapper.createObjectNode(); }
            String objectType = row[1].toString().toUpperCase(Locale.ROOT); String type = "VHL".equals(objectType) ? "VEHICLE" : "CONT".equals(objectType) ? "CONTAINER" : "PERSON";
            List<String> nameFields = "PERSON".equals(type) ? labels.personNameFields().getOrDefault(row[22].toString(), List.of()) : List.of();
            StringBuilder personName = new StringBuilder();
            for (String fieldId : nameFields) {
                String part = shownText(fieldValues.path(fieldId).asText(""), labels.selections(), row[22] + ":" + fieldId);
                if (!part.isBlank()) personName.append(personName.isEmpty() ? "" : " ").append(part);
            }
            // El identificador es el primer dato que no sea el nombre (la cédula, por lo común); si no hay otro, el primero.
            String identifier = "";
            for (int pass = 0; pass < 2 && identifier.isBlank(); pass++) {
                Iterator<Map.Entry<String, JsonNode>> values = fieldValues.fields();
                while (values.hasNext() && identifier.isBlank()) {
                    Map.Entry<String, JsonNode> value = values.next();
                    if (pass == 0 && nameFields.contains(value.getKey())) continue;
                    String text = value.getValue().asText(""); identifier = text.contains("|") ? text.substring(text.indexOf('|') + 1) : text;
                }
            }
            String shownName = properName(personName.toString()), accreditation = accreditationName(row[2].toString());
            String recordStatus = row.length > EXTRA + 1 ? row[EXTRA + 1].toString()
                : "INSIDE".equals(row[5].toString()) ? "REGISTERED" : "EXITED".equals(row[5].toString()) ? "RELEASED" : row[5].toString();
            String eventAt = (row.length > EXTRA ? row[EXTRA] : row[4]).toString();
            boolean lateExit = Boolean.TRUE.equals(row[28]);
            ObjectNode item = result.addObject().put("id", row[0].toString()).put("type", type).put("identifier", identifier)
                .put("label", (shownName.isBlank() ? accreditation : shownName) + (identifier.isBlank() ? "" : " · " + identifier))
                .put("personName", shownName).put("client", row[9] == null ? "—" : row[9].toString())
                .put("company", row[14] == null ? "—" : row[14].toString()).put("companyCode", row[13] == null ? "" : row[13].toString())
                .put("city", row[10] == null ? "—" : row[10].toString()).put("point", row[11].toString() + " · " + row[12].toString())
                .put("region", "").put("zone", "").put("status", recordStatus).put("at", eventAt)
                .put("detailTag", accreditation).put("subtitle", identifier).put("submittedBy", row[8] == null ? row[19].toString() : row[8].toString())
                .put("protocolCode", row[16].toString()).put("protocolName", row[17].toString()).put("protocolVersion", ((Number) row[18]).intValue())
                .put("comments", row[6] == null ? "" : row[6].toString()).put("applicationType", row[23].toString());
            item.set("fieldValues", fieldValues);
            // Salida tardía: no registrada a tiempo y cerrada después, con su motivo.
            item.put("lateExit", lateExit);
            if (lateExit) item.put("lateExitReason", row[29] == null ? "" : row[29].toString());
            if (row[25] != null) item.put("vehicleId", row[25].toString());
            // Campos de evidencia declarados: cada uno lleva una foto del agente, que Comando lista aparte.
            try { item.put("photoCount", row[24] == null ? 0 : mapper.readTree(row[24].toString()).size()); } catch (Exception ex) { item.put("photoCount", 0); }
            fieldsInto(item.putArray("dynamicFields"), fieldValues, row[22].toString(), labels);
            // Lo que el Agente llenó al registrar la salida (su formulario puede ser otro): vacío si la persona sigue adentro.
            JsonNode exitValues; try { exitValues = mapper.readTree(String.valueOf(row[26])); } catch (Exception ex) { exitValues = mapper.createObjectNode(); }
            if (exitValues.isObject() && !exitValues.isEmpty()) fieldsInto(item.putArray("exitFields"), exitValues, row[27].toString(), labels);
            // Salida sin formulario de Egreso: su única información es la observación (con formulario ya va entre sus campos).
            else if (row[30] != null && !row[30].toString().isBlank()) item.put("exitComments", row[30].toString());
            ArrayNode timeline = item.putArray("timeline");
            if (row[20] != null) timeline.addObject().put("id", "exit").put("at", row[20].toString()).put("title", (lateExit ? "Salida tardía registrada por " : "Salida registrada por ") + auditActor(row[21])).put("place", row[11].toString() + " · " + row[12].toString());
            timeline.addObject().put("id", "entry").put("at", row[4].toString()).put("title", "Ingreso registrado por " + auditActor(row[8] == null ? row[19] : row[8])).put("place", row[11].toString() + " · " + row[12].toString());
        }
        return result;
    }

    /** Campos llenados con su nombre en el formulario de la acreditación y el texto que se muestra (la etiqueta de una opción). */
    private static void fieldsInto(ArrayNode out, JsonNode values, String accreditation, FieldLabels labels) {
        Iterator<Map.Entry<String, JsonNode>> valueEntries = values.fields();
        while (valueEntries.hasNext()) {
            Map.Entry<String, JsonNode> valueEntry = valueEntries.next();
            String fieldKey = accreditation + ":" + valueEntry.getKey(), rawValue = valueEntry.getValue().asText("");
            int separator = rawValue.indexOf('|');
            String displayValue = separator > 0 && labels.selections().containsKey(fieldKey + ":" + rawValue.substring(0, separator))
                ? labels.selections().get(fieldKey + ":" + rawValue.substring(0, separator)) + " · " + rawValue.substring(separator + 1)
                : labels.selections().getOrDefault(fieldKey + ":" + rawValue, rawValue);
            out.addObject().put("fieldId", valueEntry.getKey())
                .put("name", labels.names().getOrDefault(fieldKey, "Campo configurado"))
                .put("value", displayValue);
        }
    }

    /** Texto de un valor guardado: «código|texto» da el texto y una opción de selección, su etiqueta. */
    /** Partículas de los apellidos que van en minúscula salvo al inicio: «Pablo César del Valle». */
    private static final Set<String> NAME_PARTICLES = Set.of("de", "del", "la", "las", "los", "y", "e", "da", "van", "von");

    /**
     * Nombre escrito igual en todos los registros, como lo tipee el guardia («RUBÉN espinoza», «pablo  CÉSAR»): cada palabra
     * con mayúscula inicial y el resto en minúscula (también tras guion o apóstrofo), partículas en minúscula, sin espacios dobles.
     */
    static String properName(String raw) {
        String text = raw == null ? "" : raw.replaceAll("\\s+", " ").trim().toLowerCase(Locale.forLanguageTag("es"));
        StringBuilder out = new StringBuilder(text.length());
        String[] words = text.split(" ");
        for (int i = 0; i < words.length; i++) {
            if (i > 0) out.append(' ');
            if (i > 0 && NAME_PARTICLES.contains(words[i])) { out.append(words[i]); continue; }
            boolean upper = true;
            for (int k = 0; k < words[i].length(); ) {
                int cp = words[i].codePointAt(k);
                out.appendCodePoint(upper ? Character.toUpperCase(cp) : cp);
                upper = cp == '-' || cp == '\'' || cp == '’';
                k += Character.charCount(cp);
            }
        }
        return out.toString();
    }

    /**
     * Nombre de la acreditación como se muestra en Bitácora (la configuración no cambia): sin signos sueltos al final
     * («Visitante Autorizado.-») y, si está todo en mayúsculas, con solo la inicial en mayúscula («VISITANTE RESIDENCIAL» →
     * «Visitante residencial»). Uno escrito con mayúsculas y minúsculas se respeta («Personal técnico de Megadatos»).
     */
    static String accreditationName(String raw) {
        String text = (raw == null ? "" : raw).replaceAll("\\s+", " ").trim().replaceAll("[\\s.\\-:;,_]+$", "");
        if (text.chars().noneMatch(Character::isLowerCase) && text.chars().anyMatch(Character::isUpperCase)) {
            text = text.toLowerCase(Locale.forLanguageTag("es"));
            text = text.substring(0, text.offsetByCodePoints(0, 1)).toUpperCase(Locale.forLanguageTag("es"))
                + text.substring(text.offsetByCodePoints(0, 1));
        }
        return text;
    }

    /** Misma acreditación en dos protocolos: por nombre, porque cada protocolo numera las suyas desde ACC-001. */
    static boolean sameAccreditation(String one, String other) {
        String name = accreditationName(one);
        return !name.isEmpty() && name.equalsIgnoreCase(accreditationName(other));
    }

    private static String shownText(String raw, Map<String, String> selections, String fieldKey) {
        int separator = raw.indexOf('|');
        return (separator > 0 ? raw.substring(separator + 1) : selections.getOrDefault(fieldKey + ":" + raw, raw)).trim();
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
