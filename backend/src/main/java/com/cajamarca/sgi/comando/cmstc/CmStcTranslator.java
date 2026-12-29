package com.cajamarca.sgi.comando.cmstc;

import com.cajamarca.sgi.comando.storage.Digests;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/**
 * Traduce un caso de SGI: Comando al contrato del STC nuevo (CM_STC): {@code POST /api/v1/integraciones/sgi-comando/registros}.
 * El STC rechaza el lote completo si un valor no está en su lista, así que un valor desconocido se detiene aquí. No toca KTASK.
 */
public final class CmStcTranslator {
    private CmStcTranslator() {}

    /**
     * Caso leído de SGI con los valores como los escribe SGI. Las consignas llevan execution, visint y command; las novedades,
     * reportStatus. Una fecha null significa que SGI no la guarda: se usa la hora en que se detectó.
     */
    public record Source(String externalId, String type, String category, String title, String description, String client, String post,
                         String agent, boolean automatic, String originExternalId, Instant createdAt, String subcategory, String incidentType,
                         String execution, Instant executionAt, String visint, Instant visintAt, String command, Instant commandAt,
                         String reportStatus, Instant reportStatusAt) {}

    /** CambioSgi del STC. */
    public record Change(String ocurridoEn, String dimension, String valor) {}

    /** RegistroSgi del STC: los nombres de los campos son los de su contrato. */
    public record Registro(String idExterno, String tipo, String categoria, String titulo, String descripcion, String cliente, String puesto,
                           String agente, String supervisor, boolean automatico, String idExternoOrigen, String creadoEn, List<Change> cambios,
                           String subcategoria, String tipoIncidente) {}

    /** registro: solo con los cambios que el STC aún no tiene. state: el estado completo, para recordarlo si el STC lo acepta. */
    public record Translation(Registro registro, Map<String, String> state, String dataHash, boolean open) {
        public boolean hasNews(String sentHash) { return !registro.cambios().isEmpty() || !dataHash.equals(sentHash); }
    }

    /** Valor de SGI que el STC no conoce. */
    public static class UnknownValue extends RuntimeException {
        UnknownValue(String field, String value) { super("Valor de SGI sin equivalencia en el STC (" + field + "): " + value); }
    }

    public static final String CONSIGNMENT = "CONSIGNA", FINDING = "HALLAZGO", VULNERABILITY = "VULNERABILIDAD", INCIDENT = "INCIDENTE";
    static final String ACCESS_CONTROL = "Control de Accesos";
    static final String EXECUTION = "EJECUCION", VISINT = "VISINT", COMMAND = "COMANDO", STATUS = "ESTADO";
    private static final String PENDING = "Pendiente", REJECTED = "Rechazado", NOT_DONE = "No Efectuado";

    private static final Map<String, String> TYPES = Map.of(CONSIGNMENT, CONSIGNMENT, "FINDING", FINDING, "VULNERABILITY", VULNERABILITY,
        "INCIDENT", INCIDENT);

    private static final Map<String, String> CATEGORIES = Map.ofEntries(
        // Consignas (type de la bandeja de Consignas, más la bitácora)
        Map.entry("CONSIGNA|RELIEF", "Relevo Operativo"), Map.entry("CONSIGNA|PATROL", "Patrulla Operativa"),
        Map.entry("CONSIGNA|ADHOC", "Consigna Ad-Hoc"), Map.entry("CONSIGNA|LOGBOOK", ACCESS_CONTROL),
        Map.entry("HALLAZGO|Orden", "Orden"), Map.entry("HALLAZGO|Limpieza", "Limpieza"), Map.entry("HALLAZGO|Mantenimiento", "Mantenimiento"),
        Map.entry("HALLAZGO|Estacionamiento", "Estacionamiento"), Map.entry("HALLAZGO|Componente de seguridad", "Componente de Seguridad"),
        Map.entry("HALLAZGO|Componente de Seguridad", "Componente de Seguridad"),
        Map.entry("VULNERABILIDAD|Acceso", "Acceso"), Map.entry("VULNERABILIDAD|Perímetro", "Perímetro"), Map.entry("VULNERABILIDAD|Interno", "Interno"),
        Map.entry("INCIDENTE|Servicio", "Servicio"), Map.entry("INCIDENTE|Seguridad", "Seguridad"), Map.entry("INCIDENTE|Administrativo", "Administrativo"));

    private static final Map<String, String> EXECUTIONS = Map.of(PENDING, PENDING, "Tardío", "Tardío", "En curso", "En Curso",
        "Efectuado", "Efectuado", "Efectuado (con obs)", "Efectuado (con obs)", "Efectuado parcialmente", "Efectuado Parcialmente",
        "Efectuado parcialmente (con obs)", "Efectuado Parcialmente (con obs)", "No efectuado", NOT_DONE);
    private static final Map<String, String> REVIEWS = Map.of(PENDING, PENDING, REJECTED, REJECTED, "Aprobado", "Aprobado");
    private static final Map<String, String> RESOLUTIONS = Map.of(PENDING, PENDING, "Rechazado sin sanción", "Rechazado sin Sanción",
        "Rechazado con sanción", "Rechazado con Sanción", "Aprobado", "Aprobado");

    /** APPROVED todavía no es el final en SGI: lo es FINALIZED. DISCARDED no cuenta como cumplida en el STC. */
    private static final Map<String, String> INCIDENT_STATES = Map.of("PENDING", "Abierto", "CONFIRMED", "En gestión", "APPROVED", "En gestión",
        "FINALIZED", "Cerrado", "DISCARDED", "Anulado");
    private static final Map<String, String> NOVELTY_STATES = Map.of("PENDING", "Reportado", "CONFIRMED", "En atención", "APPROVED", "En atención",
        "FINALIZED", "Cerrado", "DISCARDED", "Anulado");
    private static final Set<String> FINAL_STATES = Set.of("Cerrado", "Anulado");

    /** Nombres del catálogo de incidentes que solo difieren en la tilde. */
    private static final Map<String, String> SPELLING = Map.of("Documentacion", "Documentación",
        "Fallas en Seguridad Electronica", "Fallas en Seguridad Electrónica");

    /** {@code sent}: lo último que el STC aceptó de este caso, por dimensión (vacío si es nuevo). */
    public static Translation translate(Source s, Map<String, String> sent, Instant now) {
        String type = value("tipo", TYPES, s.type());
        String category = value("categoría de " + type.toLowerCase(Locale.ROOT), CATEGORIES, type + "|" + s.category());
        Map<String, String> state = new LinkedHashMap<>();
        Map<String, Instant> at = new HashMap<>();
        if (CONSIGNMENT.equals(type)) consignment(s, category, sent, state, at);
        else {
            state.put(STATUS, value("estado de la novedad", INCIDENT.equals(type) ? INCIDENT_STATES : NOVELTY_STATES, s.reportStatus()));
            at.put(STATUS, s.reportStatusAt());
        }

        // El STC aplica los cambios por fecha: van en orden y nunca con hora futura.
        List<Change> changes = new ArrayList<>();
        Instant previous = null;
        for (var e : state.entrySet()) {
            Instant when = notAfter(at.get(e.getKey()), now);
            if (previous != null && when.isBefore(previous)) when = previous;
            previous = when;
            if (!e.getValue().equals(sent.get(e.getKey()))) changes.add(new Change(when.toString(), e.getKey(), e.getValue()));
        }
        boolean incident = INCIDENT.equals(type);
        Registro r = new Registro(s.externalId(), type, category, cut(title(s, category), 200), cut(blank(s.description()), 5000),
            cut(blank(s.client()), 160), cut(blank(s.post()), 160), cut(blank(s.agent()), 120), null, s.automatic(), s.originExternalId(),
            notAfter(s.createdAt(), now).toString(), List.copyOf(changes),
            incident ? spelling(s.subcategory()) : null, incident && blank(s.subcategory()) != null ? spelling(s.incidentType()) : null);
        return new Translation(r, Collections.unmodifiableMap(state), hash(r), open(type, category, state));
    }

    private static void consignment(Source s, String category, Map<String, String> sent, Map<String, String> state, Map<String, Instant> at) {
        String execution = value("estado de ejecución", EXECUTIONS, s.execution());
        state.put(EXECUTION, execution); at.put(EXECUTION, s.executionAt());
        if (NOT_DONE.equals(execution)) {
            // Sin este dato el STC lo tomaría como «Rechazado con Sanción»; en SGI espera a Comando hasta que se resuelve.
            state.put(COMMAND, value("resolución de Comando", RESOLUTIONS, s.command() == null ? PENDING : s.command()));
            at.put(COMMAND, s.commandAt());
            return;
        }
        if (!execution.startsWith("Efectuado") || s.visint() == null) return;
        String review = value("validación VISINT", REVIEWS, s.visint());
        // Control de Accesos no pasa por VISINT en el STC: solo se informa el rechazo, y su cambio si ya se había informado.
        if (ACCESS_CONTROL.equals(category) && !REJECTED.equals(review) && !sent.containsKey(VISINT)) return;
        state.put(VISINT, review); at.put(VISINT, s.visintAt());
        if (REJECTED.equals(review)) {
            state.put(COMMAND, value("resolución de Comando", RESOLUTIONS, s.command() == null ? PENDING : s.command()));
            at.put(COMMAND, s.commandAt());
        }
    }

    /**
     * Si el caso todavía puede cambiar y se sigue revisando. Igual que en el STC, salvo un «Efectuado» sin VISINT: allá ya está terminado,
     * pero la revisión puede llegar después.
     */
    private static boolean open(String type, String category, Map<String, String> state) {
        if (!CONSIGNMENT.equals(type)) return !FINAL_STATES.contains(state.get(STATUS));
        String execution = state.get(EXECUTION), review = state.get(VISINT), command = state.get(COMMAND);
        if (NOT_DONE.equals(execution) || REJECTED.equals(review)) return PENDING.equals(command);
        if (!execution.startsWith("Efectuado")) return true;
        return !ACCESS_CONTROL.equals(category) && !"Aprobado".equals(review);
    }

    private static String value(String field, Map<String, String> table, String sgi) {
        String v = sgi == null ? null : table.get(sgi.trim());
        if (v == null) throw new UnknownValue(field, sgi);
        return v;
    }
    private static String title(Source s, String category) { String t = blank(s.title()); return t == null ? category : t; }
    private static String spelling(String v) { String t = blank(v); return t == null ? null : SPELLING.getOrDefault(t, t); }
    /** La bandeja de SGI pinta «—» cuando no hay dato. */
    private static String blank(String v) { return v == null || v.isBlank() || "—".equals(v.trim()) ? null : v.trim(); }
    private static String cut(String v, int max) { return v == null || v.length() <= max ? v : v.substring(0, max); }
    private static Instant notAfter(Instant v, Instant now) { return v == null || v.isAfter(now) ? now : v; }

    /** Huella de los datos (sin estados ni fecha de creación, que el STC no vuelve a leer). */
    private static String hash(Registro r) {
        return Digests.sha256Hex(String.join("\n|", Arrays.asList(r.categoria(), r.titulo(), text(r.descripcion()), text(r.cliente()),
            text(r.puesto()), text(r.agente()), text(r.subcategoria()), text(r.tipoIncidente()))).getBytes(StandardCharsets.UTF_8));
    }
    private static String text(String v) { return v == null ? "" : v; }
}
