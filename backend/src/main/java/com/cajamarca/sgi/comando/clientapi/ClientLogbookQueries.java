package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.text.Normalizer;
import java.util.*;

/**
 * IF05: registros de Bitácora del rango (filtro sobre {@code captured_at}), del más reciente al más antiguo.
 *
 * <p>Los campos fijos del contrato salen del <b>rol semántico</b> de cada campo del protocolo
 * ({@code logbook_protocol_field.semantic_role}, V195): SUBJECT_NAME, IDENTITY_DOCUMENT, COMPANY, RESPONSIBLE,
 * DESCRIPTION, REASON y AUTHORIZED_BY. El valor se muestra como en la pantalla de Bitácora de Comando
 * ({@code LogbookRecordViews}): una opción de selección sale con su etiqueta y un valor "código|texto" con el texto.</p>
 *
 * <p>Mientras un protocolo no tenga roles configurados, {@code document} sigue la regla del identificador de Comando
 * (el primer valor no vacío del registro), con el nombre de su campo como etiqueta. Los documentos personales (DNI, CE,
 * pasaporte, credencial) y, en personas, cualquier identificación de tipo desconocido salen enmascarados.</p>
 */
@ApplicationScoped
public class ClientLogbookQueries {
    static final Set<String> OBJECT_TYPES = Set.of("PAX", "VHL", "CONT");
    static final Set<String> STATUSES = Set.of("INSIDE", "EXITED");
    private static final Set<String> PERSONAL_DOCUMENTS = Set.of("DNI", "CE", "PASAPORTE", "CREDENCIAL");

    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;

    record Field(String name, String fieldType, String role, Map<String, String> options) {}

    private static final String FROM = """
        from operator_logbook_record lr
        join logbook_protocol lp on lp.id=lr.protocol_id and lp.instance_country_id=lr.instance_country_id
        join point pt on pt.id=lr.point_id and pt.instance_country_id=lr.instance_country_id
        """ + ClientSql.POINT_CLIENT + """
        left join post po on po.id=lr.post_id and po.instance_country_id=lr.instance_country_id
        left join logbook_accreditation a on a.id=lr.accreditation_id and a.instance_country_id=lr.instance_country_id
        left join employee_operational_snapshot e on e.employee_id=lr.employee_id and e.instance_country_id=lr.instance_country_id
        left join logbook_vehicle v on v.id=lr.vehicle_id and v.instance_country_id=lr.instance_country_id
        where lr.instance_country_id=:t and lr.status in ('INSIDE','EXITED') and lr.captured_at>=:from and lr.captured_at<:to
        """;

    @Transactional
    public LogbookPage records(ClientRequest r, UUID pointId, String objectType, String status, ClientParams.Range range,
                               ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        if (r.scope().empty()) return new LogbookPage(paging.page(), paging.size(), 0, null, List.of());
        StringBuilder where = new StringBuilder(FROM).append(" and ").append(r.scope().points("pt"));
        if (pointId != null) where.append(" and pt.id=:point");
        if (objectType != null) where.append(" and lp.object_type=:objectType");
        if (status != null) where.append(" and lr.status=:status");

        long total = ClientSql.count(bind(em.createNativeQuery("select count(*) " + where), r, pointId, objectType, status, range));
        List<Object[]> rows = ClientSql.rows(bind(em.createNativeQuery("""
            select lr.id, pt.id, cl.id, po.id, po.name, lp.object_type, lr.status, lr.captured_at, lr.exited_at,
                   lr.field_values_json, lr.accreditation_id, a.name, lr.employee_id, e.full_name, v.plate
            """ + where + " order by lr.captured_at desc, lr.id"), r, pointId, objectType, status, range)
            .setFirstResult(paging.offset()).setMaxResults(paging.size()));
        if (rows.isEmpty()) return new LogbookPage(paging.page(), paging.size(), total, null, List.of());

        Set<UUID> accreditations = new LinkedHashSet<>();
        List<UUID> ids = new ArrayList<>();
        for (Object[] x : rows) { ids.add(Rows.uuid(x[0])); if (x[10] != null) accreditations.add(Rows.uuid(x[10])); }
        Map<String, Field> fields = fields(r.tenant(), accreditations);
        Map<UUID, List<EvidenceRef>> evidence = ClientSql.evidence(em, r.tenant(), """
            select te.group_id, e.id, e.content_type, e.captured_at
            from task_execution te
            """ + ClientSql.TASK_EVIDENCE + """
            where te.instance_country_id=:t and te.target_type='LOGBOOK_FIELD' and te.group_id in (:ids)
            order by e.captured_at, e.id
            """, ids);

        List<LogbookRecord> items = new ArrayList<>();
        for (Object[] x : rows) {
            UUID id = Rows.uuid(x[0]);
            UUID accreditation = Rows.uuid(x[10]);
            String type = Rows.str(x[5]);
            Map<String, String> shownByRole = new HashMap<>(), rawByRole = new HashMap<>();
            Map<String, Field> fieldByRole = new HashMap<>();
            String firstValue = null;
            Field firstField = null;
            for (Map.Entry<String, String> v : values(Rows.str(x[9])).entrySet()) {
                Field f = accreditation == null ? null : fields.get(accreditation + ":" + v.getKey());
                if (f != null && "IMAGEN".equals(f.fieldType())) continue; // la foto va en evidence, no como texto
                String shown = display(f, v.getValue());
                if (shown == null) continue;
                String identifier = identifier(v.getValue());
                if (firstValue == null && identifier != null) { firstValue = identifier; firstField = f; }
                if (f != null && f.role() != null && !shownByRole.containsKey(f.role())) {
                    shownByRole.put(f.role(), shown);
                    rawByRole.put(f.role(), v.getValue());
                    fieldByRole.put(f.role(), f);
                }
            }
            IdentityDocument document = rawByRole.containsKey("IDENTITY_DOCUMENT")
                ? document(fieldByRole.get("IDENTITY_DOCUMENT"), rawByRole.get("IDENTITY_DOCUMENT"), type)
                : firstValue == null ? null
                : build(firstField != null && firstField.name() != null ? firstField.name()
                    : Rows.text(x[11]) != null ? Rows.text(x[11]) : "Identificación", firstValue, type);
            items.add(new LogbookRecord(id, Rows.uuid(x[1]), Rows.uuid(x[2]), Rows.uuid(x[3]), Rows.text(x[4]), type,
                Rows.str(x[6]), Rows.instant(x[7]), Rows.instant(x[8]), shownByRole.get("SUBJECT_NAME"), document,
                shownByRole.get("COMPANY"), shownByRole.get("RESPONSIBLE"), shownByRole.get("DESCRIPTION"), Rows.text(x[14]),
                shownByRole.get("REASON"), shownByRole.get("AUTHORIZED_BY"),
                ClientSql.person(Rows.uuid(x[12]), Rows.text(x[13]), "Agente de seguridad"), evidence.getOrDefault(id, List.of())));
        }
        return new LogbookPage(paging.page(), paging.size(), total, null, items);
    }

    /**
     * Registros del rango por Punto (los mismos que {@link #records}): sin salida ({@code exited_at} nulo) y con ingreso
     * desde {@code since} (sin {@code since}, desde {@code from}). Los Puntos sin registros en el rango no salen.
     */
    @Transactional
    public LogbookSummaryPage summary(ClientRequest r, UUID pointId, ClientParams.Range range, java.time.Instant since) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        java.time.Instant sinceOrFrom = since == null ? range.from() : since;
        if (r.scope().empty())
            return new LogbookSummaryPage(0, 0, 0, null, range.from(), range.to(), sinceOrFrom, List.of());
        StringBuilder where = new StringBuilder("""
            from operator_logbook_record lr
            join logbook_protocol lp on lp.id=lr.protocol_id and lp.instance_country_id=lr.instance_country_id
            join point pt on pt.id=lr.point_id and pt.instance_country_id=lr.instance_country_id
            """ + ClientSql.POINT_CLIENT + """
            where lr.instance_country_id=:t and lr.status in ('INSIDE','EXITED') and lr.captured_at>=:from and lr.captured_at<:to
            """).append(" and ").append(r.scope().points("pt"));
        if (pointId != null) where.append(" and pt.id=:point");
        List<Object[]> rows = ClientSql.rows(bind(em.createNativeQuery(
            "select pt.id, count(*) filter (where lr.exited_at is null), count(*) filter (where lr.captured_at>=:since) "
            + where + " group by pt.id order by pt.id"), r, pointId, null, null, range).setParameter("since", sinceOrFrom));
        List<PointLogbookSummary> items = rows.stream().map(x -> new PointLogbookSummary(Rows.uuid(x[0]),
            ((Number) x[1]).intValue(), ((Number) x[2]).intValue())).toList();
        return new LogbookSummaryPage(0, items.size(), items.size(), null, range.from(), range.to(), sinceOrFrom, items);
    }

    private static Query bind(Query q, ClientRequest r, UUID pointId, String objectType, String status, ClientParams.Range range) {
        ClientSql.scoped(q, r).setParameter("from", range.from()).setParameter("to", range.to());
        if (pointId != null) q.setParameter("point", pointId);
        if (objectType != null) q.setParameter("objectType", objectType);
        if (status != null) q.setParameter("status", status);
        return q;
    }

    /** Campos de las acreditaciones de la página, con clave "acreditación:campo" como en LogbookRecordViews. */
    private Map<String, Field> fields(UUID tenant, Collection<UUID> accreditations) {
        Map<String, Field> out = new HashMap<>();
        if (accreditations.isEmpty()) return out;
        for (Object[] f : ClientSql.rows(em.createNativeQuery("""
            select accreditation_id, id, name, field_type, semantic_role, options_json from logbook_protocol_field
            where instance_country_id=:t and accreditation_id in (:ids) order by accreditation_id, section, sort_order
            """).setParameter("t", tenant).setParameter("ids", accreditations))) {
            Map<String, String> options = new HashMap<>();
            try {
                for (JsonNode o : mapper.readTree(f[5] == null ? "[]" : f[5].toString()))
                    options.put(o.path("code").asText(), o.path("label").asText());
            } catch (Exception ignored) {}
            out.put(Rows.uuid(f[0]) + ":" + Rows.uuid(f[1]), new Field(Rows.text(f[2]), Rows.str(f[3]), Rows.text(f[4]), options));
        }
        return out;
    }

    /** Valores del registro en el orden guardado (el mismo orden que usa Comando para su identificador). */
    private Map<String, String> values(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            JsonNode node = mapper.readTree(json == null ? "{}" : json);
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                out.put(e.getKey(), e.getValue().isNull() ? "" : e.getValue().asText(""));
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** Valor visible: etiqueta de la opción, o el texto de un valor "código|texto" (LogbookRecordViews). Null si está vacío. */
    static String display(Field f, String raw) {
        if (raw == null || raw.isBlank()) return null;
        int separator = raw.indexOf('|');
        if (f != null && separator > 0 && f.options().containsKey(raw.substring(0, separator))) {
            String text = raw.substring(separator + 1).trim();
            String label = f.options().get(raw.substring(0, separator));
            return text.isEmpty() ? label : label + " · " + text;
        }
        if (f != null && f.options().containsKey(raw)) return f.options().get(raw);
        String value = separator >= 0 ? raw.substring(separator + 1) : raw;
        return value.isBlank() ? null : value.trim();
    }

    /** Regla del identificador de Comando: el texto después de "|" si lo hay. Null si queda vacío. */
    static String identifier(String raw) {
        if (raw == null) return null;
        String value = raw.contains("|") ? raw.substring(raw.indexOf('|') + 1) : raw;
        return value.isBlank() ? null : value.trim();
    }

    /** Documento del campo con rol IDENTITY_DOCUMENT; si el valor es "opción|número", la opción es la etiqueta. */
    static IdentityDocument document(Field f, String raw, String objectType) {
        String number = identifier(raw);
        if (number == null) return null;
        int separator = raw.indexOf('|');
        String option = separator > 0 ? f.options().get(raw.substring(0, separator)) : null;
        String label = option != null && !option.isBlank() ? option : f.name() != null ? f.name() : "Documento";
        return build(label, number, objectType);
    }

    static IdentityDocument build(String label, String number, String objectType) {
        String type = documentType(label);
        boolean masked = PERSONAL_DOCUMENTS.contains(type) || "PAX".equals(objectType) && "OTRO".equals(type);
        return new IdentityDocument(type, label, masked ? mask(number) : number, masked);
    }

    /** Tipo del contrato según la etiqueta ("Cédula", "DNI", "Placa", "Guía de remisión", "S/N"…). */
    static String documentType(String label) {
        if (label == null) return "OTRO";
        String l = Normalizer.normalize(label, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        if (l.contains("dni") || l.contains("cedula") || l.contains("documento nacional")) return "DNI";
        if (l.matches(".*\\bce\\b.*") || l.contains("extranjeria")) return "CE";
        if (l.contains("pasaporte")) return "PASAPORTE";
        if (l.contains("credencial") || l.contains("fotocheck") || l.contains("carnet") || l.contains("carne")) return "CREDENCIAL";
        if (l.contains("placa")) return "PLACA";
        if (l.contains("guia")) return "GUIA";
        if (l.contains("serie") || l.contains("s/n")) return "SERIE";
        if (l.contains("lote")) return "LOTE";
        return "OTRO";
    }

    /** "••••" y los últimos 4 caracteres; los valores de 4 o menos se ocultan completos. */
    static String mask(String number) {
        String n = number.trim();
        return n.length() <= 4 ? "••••" : "••••" + n.substring(n.length() - 4);
    }
}
