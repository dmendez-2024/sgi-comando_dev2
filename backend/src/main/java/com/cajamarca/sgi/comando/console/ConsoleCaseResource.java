package com.cajamarca.sgi.comando.console;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.communication.CommunicationConfig;
import com.cajamarca.sgi.comando.communication.CommunicationMessage;
import com.cajamarca.sgi.comando.communication.CommunicationSender;
import com.cajamarca.sgi.comando.communication.CommunicationService;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * COM-03 · Caso de la Consola: mensajes pregrabados al agente y trazabilidad cronológica.
 * <ul>
 *   <li>{@code POST /{caseId}/messages}: envía un mensaje bidireccional de Comunicación al agente del caso y deja
 *       constancia en {@code console_case_message}. Mismos roles y alcance que Comunicación; no reenvía el mismo texto
 *       al mismo caso dentro de {@link #DUPLICATE_WINDOW_MINUTES} minutos.</li>
 *   <li>{@code GET /{caseId}/timeline}: cada cambio de estado con fecha y hora, quién (si aplica), qué hizo (si aplica) y
 *       si fue automático, del agente o manual. Se arma con lo que ya guarda cada fuente (ejecución, VISINT, decisión de
 *       Monitoreo, incidente, sanción y su historial, mensajes), así que sirve también para casos anteriores.</li>
 * </ul>
 */
@Path("/api/console/cases")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","MONITOR"})
public class ConsoleCaseResource {
    static final int DUPLICATE_WINDOW_MINUTES = 10;
    /** Origen del evento: lo hizo el sistema, el agente desde la app o un usuario de Comando. */
    public static final String AUTOMATIC = "AUTOMATIC", AGENT = "AGENT", MANUAL = "MANUAL";

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject CommunicationSender sender;
    @Inject CommunicationConfig config;
    @Inject CommunicationService communication;

    public record MessageRequest(UUID clientRequestId, UUID employeeId, UUID companyId, String phraseKind, String text) {}
    public record MessageResult(UUID messageId, Instant sentAt, String deliveryStatus) {}
    /** reasonCode y validationType: solo en el resultado de VISINT, para que la pantalla explique el código en palabras. */
    public record Event(Instant at, String state, String actor, String actorRole, String action, String detail, String origin,
                        String reasonCode, String validationType) {
        public Event(Instant at, String state, String actor, String actorRole, String action, String detail, String origin) {
            this(at, state, actor, actorRole, action, detail, origin, null, null);
        }
    }

    @POST @Path("/{caseId}/messages") @Transactional
    public MessageResult send(@PathParam("caseId") String caseId, MessageRequest body) {
        if (!config.enabled()) throw new NotFoundException("Comunicación no está habilitada");
        String id = caseId(caseId);
        if (body == null || body.clientRequestId() == null) throw new BadRequestException("clientRequestId es obligatorio");
        if (body.employeeId() == null) throw new BadRequestException("El caso no tiene un agente al que escribir.");
        if (body.companyId() == null) throw new BadRequestException("El caso no tiene compañía.");
        String kind = body.phraseKind() == null || body.phraseKind().isBlank() ? null : body.phraseKind().trim();
        if (kind != null && !ConsoleQuickPhraseResource.AGENT_KINDS.contains(kind)) throw new BadRequestException("Tipo de mensaje no válido.");
        String text = body.text() == null ? "" : body.text().strip();
        if (text.isEmpty()) throw new BadRequestException("Elija el mensaje a enviar.");
        if (text.length() > 1000) throw new BadRequestException("El mensaje admite hasta 1000 caracteres.");
        scope.requireCompanyForCompanyRoles(body.companyId());
        UUID t = tenant.instanceCountryId();

        // Reintento del mismo envío (misma clientRequestId): devuelve lo ya registrado, sin un segundo mensaje.
        List<?> again = em.createNativeQuery("""
            select cm.communication_message_id, cm.sent_at, m.delivery_status from console_case_message cm
              join communication_message m on m.id=cm.communication_message_id
             where cm.instance_country_id=:t and cm.case_id=:c and m.client_request_id=:r""")
            .setParameter("t", t).setParameter("c", id).setParameter("r", body.clientRequestId()).getResultList();
        if (!again.isEmpty()) return result((Object[]) again.getFirst());
        Number recent = (Number) em.createNativeQuery("""
            select count(*) from console_case_message where instance_country_id=:t and case_id=:c and employee_id=:e
               and lower(text)=lower(:text) and sent_at>:since""")
            .setParameter("t", t).setParameter("c", id).setParameter("e", body.employeeId()).setParameter("text", text)
            .setParameter("since", Instant.now().minus(DUPLICATE_WINDOW_MINUTES, ChronoUnit.MINUTES)).getSingleResult();
        if (recent.longValue() > 0)
            throw new WebApplicationException(jakarta.ws.rs.core.Response.status(409).type(MediaType.APPLICATION_JSON).entity(Map.of(
                "code", "DUPLICATE_MESSAGE",
                "message", "Este mensaje ya se envió al agente hace menos de " + DUPLICATE_WINDOW_MINUTES + " minutos.")).build());

        CommunicationSender.Sender who = sender.current();
        CommunicationService.SendResult sent = communication.send(t, who, new CommunicationService.SendRequest(body.clientRequestId(),
            body.companyId(), CommunicationMessage.TARGET_AGENTS, null, List.of(body.employeeId()), CommunicationMessage.TWO_WAY, text,
            List.of(), false, false, false), body.clientRequestId().toString());
        Instant now = Instant.now();
        em.createNativeQuery("""
            insert into console_case_message(id, instance_country_id, case_id, communication_message_id, employee_id, phrase_kind,
                                             text, sent_by, sent_by_role, sent_at)
            values(:id, :t, :c, :m, :e, :k, :text, :by, :role, :at)""")
            .setParameter("id", UUID.randomUUID()).setParameter("t", t).setParameter("c", id).setParameter("m", sent.messageId())
            .setParameter("e", body.employeeId()).setParameter("k", kind).setParameter("text", text)
            .setParameter("by", who.username()).setParameter("role", who.role()).setParameter("at", now).executeUpdate();
        CommunicationMessage m = CommunicationMessage.findById(sent.messageId());
        return new MessageResult(sent.messageId(), now, m == null ? null : m.deliveryStatus);
    }

    @GET @Path("/{caseId}/timeline") @Transactional
    public List<Event> timeline(@PathParam("caseId") String caseId) {
        String id = caseId(caseId);
        UUID t = tenant.instanceCountryId();
        List<Event> out = new ArrayList<>();
        if (id.startsWith("visint:")) visint(t, uuid(id.substring("visint:".length())), out);
        else if (id.startsWith("noncompliance:")) nonCompliance(t, id.substring("noncompliance:".length()), out);
        messages(t, id, out);
        out.sort(Comparator.comparing(Event::at, Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }

    // ---- VISINT: ejecución del agente → resultado de VISINT → decisión de Monitoreo → incidente → sanción ----
    @SuppressWarnings("unchecked")
    private void visint(UUID t, UUID reviewId, List<Event> out) {
        List<Object[]> main = em.createNativeQuery("""
            select x.patrol_execution_id, x.group_id, r.standard_target_type, x.id from visual_review r
              join task_execution x on x.id=r.task_execution_id and x.instance_country_id=r.instance_country_id
             where r.instance_country_id=:t and r.id=:r""").setParameter("t", t).setParameter("r", reviewId).getResultList();
        if (main.isEmpty()) throw new NotFoundException("Caso no encontrado");
        Object[] m = main.getFirst();
        // Revisiones que forman la excepción: los hitos de la ronda, los documentos del mismo ingreso de Bitácora o la propia.
        String scopeSql = m[0] != null ? "x.patrol_execution_id=:g"
            : "LOGBOOK_FIELD".equals(m[2]) && m[1] != null ? "x.group_id=:g and r.standard_target_type='LOGBOOK_FIELD'" : "r.id=:g";
        Object group = m[0] != null ? m[0] : "LOGBOOK_FIELD".equals(m[2]) && m[1] != null ? m[1] : reviewId;
        List<Object[]> rows = em.createNativeQuery("""
            select r.id, x.executed_at, coalesce(e.full_name, x.username), r.reviewed_at, r.status, r.findings,
                   r.monitor_decision, %s, r.monitor_role, r.monitor_at, r.monitor_comment, x.observation, r.reason_code, r.validation_type
              from visual_review r
              join task_execution x on x.id=r.task_execution_id and x.instance_country_id=r.instance_country_id
              left join employee_operational_snapshot e on e.employee_id=x.employee_id and e.instance_country_id=x.instance_country_id
             where r.instance_country_id=:t and %s
             order by x.executed_at""".formatted(userName("r.monitor_by"), scopeSql)).setParameter("t", t).setParameter("g", group).getResultList();
        boolean round = m[0] != null;
        Object[] first = rows.getFirst();
        String observation = rows.stream().map(r -> str(r[11])).filter(s -> s != null && !s.isBlank()).findFirst().orElse(null);
        out.add(new Event(instant(first[1]), observation == null ? "Efectuado" : "Efectuado (con obs)", str(first[2]), "Agente",
            round ? "Registró la ronda en la app del Operador" : "Registró la ejecución en la app del Operador", observation, AGENT));
        // VISINT: un evento con el último resultado (en una ronda, cuántos hitos no cumplen).
        Object[] lastReview = rows.stream().filter(r -> r[3] != null).max(Comparator.comparing(r -> instant(r[3]))).orElse(null);
        if (lastReview != null) {
            long failed = rows.stream().filter(r -> "FAILED".equals(r[4])).count();
            String state = failed > 0 ? "VISINT: Rechazado" : "PASSED".equals(lastReview[4]) ? "VISINT: Aprobado" : "VISINT: Sin resultado";
            String detail = round ? failed + " de " + rows.size() + " hitos no cumplen el umbral." : str(lastReview[5]);
            Object[] reasoned = rows.stream().filter(r -> "FAILED".equals(r[4]) && r[12] != null).findFirst().orElse(lastReview);
            out.add(new Event(instant(lastReview[3]), state, "VISINT", null, "Evaluó la evidencia", detail, AUTOMATIC,
                failed > 0 || !"PASSED".equals(lastReview[4]) ? str(reasoned[12]) : null, str(reasoned[13])));
        }
        // Monitoreo: la decisión (en una ronda, la última de sus hitos, con el conteo).
        Object[] decided = rows.stream().filter(r -> r[9] != null).max(Comparator.comparing(r -> instant(r[9]))).orElse(null);
        if (decided != null) {
            boolean anyConfirmed = rows.stream().anyMatch(r -> "CONFIRMED".equals(r[6]));
            String detail = round ? rows.stream().filter(r -> "CONFIRMED".equals(r[6])).count() + " hitos no cumplen. " + nz(str(decided[10]))
                : str(decided[10]);
            out.add(new Event(instant(decided[9]), anyConfirmed ? "Comando: Rechazado" : "Comando: Aprobado", str(decided[7]), str(decided[8]),
                anyConfirmed ? "Marcó «no cumple»" : "Marcó «sí cumple»", blankToNull(detail), MANUAL));
        }
        List<String> ids = rows.stream().map(r -> r[0].toString()).toList();
        List<Object[]> incidents = em.createNativeQuery("""
            select i.id, i.code, i.created_at, i.created_by, i.status from incident_notification i
             where i.instance_country_id=:t and i.payload_json like '%"visintReviewId"%'
               and cast(i.payload_json as jsonb)->>'visintReviewId' in (:ids) order by i.created_at""")
            .setParameter("t", t).setParameter("ids", ids).getResultList();
        for (Object[] i : incidents) {
            boolean draft = "DRAFT".equals(i[4]);
            out.add(new Event(instant(i[2]), draft ? "Incidente en borrador" : "Incidente emitido", str(i[3]), null,
                (draft ? "Guardó el borrador del incidente " : "Emitió el incidente ") + nz(str(i[1])), null, MANUAL));
            sanctions(t, "INCIDENT", (UUID) i[0], out);
        }
    }

    // ---- Incumplimientos del turno: lo que se esperaba, cuándo venció y la sanción automática ----
    @SuppressWarnings("unchecked")
    private void nonCompliance(UUID t, String key, List<Event> out) {
        int colon = key.indexOf(':');
        if (colon < 0) throw new BadRequestException("Caso no válido");
        String kind = key.substring(0, colon);
        UUID id = uuid(key.substring(colon + 1));
        switch (kind) {
            case "PATRULLA" -> {
                List<Object[]> r = em.createNativeQuery("""
                    select o.window_start, o.window_end, pd.name from operator_shift_patrol_omission o
                      left join patrol_definition pd on pd.id=o.patrol_definition_id and pd.instance_country_id=o.instance_country_id
                     where o.instance_country_id=:t and o.id=:id""").setParameter("t", t).setParameter("id", id).getResultList();
                if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
                Object[] o = r.getFirst();
                out.add(new Event(instant(o[0]), "Pendiente", "SGI", null, "Abrió la ventana de la patrulla " + quoted(o[2]), null, AUTOMATIC));
                out.add(new Event(instant(o[1]), "No efectuado", "SGI", null, "Cerró la ventana sin registro de la patrulla", null, AUTOMATIC));
                sanctions(t, "SYSTEM", id, out);
            }
            case "PATRULLA_INCOMPLETA" -> {
                List<Object[]> r = em.createNativeQuery("""
                    select pe.started_at, pe.finished_at, coalesce(e.full_name, pe.username), sh.ends_at from patrol_execution pe
                      left join operational_assignment a on a.id=pe.assignment_id and a.instance_country_id=pe.instance_country_id
                      left join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                      left join employee_operational_snapshot e on e.employee_id=pe.employee_id and e.instance_country_id=pe.instance_country_id
                     where pe.instance_country_id=:t and pe.id=:id""").setParameter("t", t).setParameter("id", id).getResultList();
                if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
                Object[] p = r.getFirst();
                out.add(new Event(instant(p[0]), "En curso", str(p[2]), "Agente", "Inició la patrulla en la app del Operador", null, AGENT));
                Instant end = p[1] != null ? instant(p[1]) : instant(p[3]);
                out.add(new Event(end, "Efectuado parcialmente", "SGI", null,
                    p[1] != null ? "La ronda se cerró sin todos los hitos" : "Terminó el turno sin cerrar la ronda", null, AUTOMATIC));
            }
            case "CONSIGNA" -> {
                List<Object[]> r = em.createNativeQuery("""
                    select coalesce(cc.occurred_at, cc.created_at), c.code, c.title, cc.comment from consignment_compliance cc
                      join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id
                     where cc.instance_country_id=:t and cc.id=:id""").setParameter("t", t).setParameter("id", id).getResultList();
                if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
                Object[] c = r.getFirst();
                out.add(new Event(instant(c[0]), "No efectuado", "SGI", null, "Registró la consigna " + nz(str(c[1])) + " " + quoted(c[2]) + " como no cumplida",
                    str(c[3]), AUTOMATIC));
                sanctions(t, "SYSTEM", id, out);
            }
            case "RELEVO" -> {
                List<Object[]> r = em.createNativeQuery("""
                    select sh.starts_at, (select min(s.received_at) from operator_relief_submission s
                                           where s.instance_country_id=a.instance_country_id and s.assignment_id=a.id),
                           coalesce(e.full_name, '')
                      from operational_assignment a
                      join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                      left join employee_operational_snapshot e on e.employee_id=coalesce(a.actual_employee_id, a.employee_id)
                                                               and e.instance_country_id=a.instance_country_id
                     where a.instance_country_id=:t and a.id=:id""").setParameter("t", t).setParameter("id", id).getResultList();
                if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
                Object[] a = r.getFirst();
                out.add(new Event(instant(a[0]), "Pendiente", "SGI", null, "Inició el turno sin relevo registrado", null, AUTOMATIC));
                if (a[1] != null) out.add(new Event(instant(a[1]), "Tardío", str(a[2]), "Agente", "Registró el relevo después de la hora de inicio", null, AGENT));
            }
            default -> throw new BadRequestException("Caso no válido");
        }
    }

    /** La sanción del origen y cada paso de su historial (registro, aprobación, impugnación o firmeza, avisos de DHO). */
    @SuppressWarnings("unchecked")
    private void sanctions(UUID t, String originType, UUID originId, List<Event> out) {
        List<Object[]> rows = em.createNativeQuery("""
            select h.created_at, h.action, h.resulting_status, %s, h.actor_role, h.comment from sanction s
              join sanction_history h on h.sanction_id=s.id and h.instance_country_id=s.instance_country_id
             where s.instance_country_id=:t and s.origin_type=:o and s.origin_id=:id order by h.created_at""".formatted(userName("h.actor")))
            .setParameter("t", t).setParameter("o", originType).setParameter("id", originId).getResultList();
        for (Object[] h : rows) {
            String action = str(h[1]);
            boolean automatic = "SISTEMA".equals(h[4]) || "SYSTEM_DETECT".equals(action) || "AUTO_FIRM".equals(action) || "DHO_STATUS".equals(action);
            out.add(new Event(instant(h[0]), "Sanción " + SANCTION_STATUS.getOrDefault(str(h[2]), nz(str(h[2])).toLowerCase(Locale.ROOT)),
                str(h[3]), str(h[4]), SANCTION_ACTION.getOrDefault(action, action), str(h[5]), automatic ? AUTOMATIC : MANUAL));
        }
    }

    /** Mensajes al agente: quién lo envió con su nombre (el mismo que ve el agente en Comunicación; sin nombre, su usuario). */
    @SuppressWarnings("unchecked")
    private void messages(UUID t, String caseId, List<Event> out) {
        List<Object[]> rows = em.createNativeQuery("""
            select cm.sent_at, coalesce(nullif(btrim(m.sender_name),''), cm.sent_by), cm.sent_by_role, cm.text, m.delivery_status from console_case_message cm
              left join communication_message m on m.id=cm.communication_message_id
             where cm.instance_country_id=:t and cm.case_id=:c order by cm.sent_at""")
            .setParameter("t", t).setParameter("c", caseId).getResultList();
        for (Object[] r : rows)
            out.add(new Event(instant(r[0]), "Mensaje al agente", str(r[1]), str(r[2]),
                "Envió un mensaje pregrabado por Comunicación" + delivery(str(r[4])), str(r[3]), MANUAL));
    }

    static final Map<String, String> SANCTION_STATUS = Map.of("PENDING_APPROVAL", "pendiente de aprobación", "APPROVED", "aprobada",
        "REJECTED", "rechazada", "REGISTERED", "registrada", "IMPUGNED", "impugnada", "FIRM", "firme", "ANNULLED", "anulada");
    static final Map<String, String> SANCTION_ACTION = Map.of("SYSTEM_DETECT", "Generó la sanción automática", "REGISTER", "Registró la sanción",
        "APPROVE", "Aprobó la sanción", "REJECT", "Rechazó la sanción", "AUTO_FIRM", "Venció el plazo de impugnación",
        "DHO_STATUS", "DHO actualizó la sanción", "SIMULATE", "Simuló la sanción");

    private static String delivery(String status) {
        return switch (status == null ? "" : status) {
            case "READ" -> " (leído)";
            case "DELIVERED" -> " (entregado)";
            case "SENT" -> " (enviado)";
            case "FAILED" -> " (no entregado)";
            default -> "";
        };
    }

    /** Solo casos de consignas: VISINT, incumplimientos y ejecuciones. */
    static String caseId(String raw) {
        String id = raw == null ? "" : raw.trim();
        if (id.length() > 160 || !(id.startsWith("visint:") || id.startsWith("noncompliance:") || id.startsWith("execution:")))
            throw new BadRequestException("Caso no válido");
        return id;
    }

    private MessageResult result(Object[] r) { return new MessageResult((UUID) r[0], instant(r[1]), str(r[2])); }
    private static UUID uuid(String s) {
        try { return UUID.fromString(s); } catch (IllegalArgumentException e) { throw new BadRequestException("Caso no válido"); }
    }
    private static Instant instant(Object o) {
        if (o == null) return null;
        if (o instanceof Instant i) return i;
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        if (o instanceof java.sql.Timestamp ts) return ts.toInstant();
        return Instant.parse(o.toString());
    }
    /**
     * Nombre de la persona detrás de un usuario guardado (quien decidió o gestionó), con el criterio de CommunicationSender:
     * su empleado (operator_employee_binding o correo corporativo), si no app_user.display_name, y si no el usuario mismo.
     * La consulta debe tener el parámetro :t (Instancia-País).
     */
    public static String userName(String column) {
        return """
            coalesce(
              (select es.full_name from operator_employee_binding ub join employee_operational_snapshot es
                  on es.employee_id=ub.employee_id and es.instance_country_id=ub.instance_country_id
                where ub.instance_country_id=:t and ub.username=%1$s and ub.active limit 1),
              (select es.full_name from employee_operational_snapshot es
                where es.instance_country_id=:t and lower(es.corporate_email)=lower(%1$s) order by es.updated_from_source_at desc limit 1),
              (select au.display_name from app_user au where au.instance_country_id=:t and au.username=%1$s limit 1),
              %1$s)""".formatted(column);
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }
    private static String nz(String s) { return s == null ? "" : s; }
    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }
    private static String quoted(Object o) { return o == null ? "" : "«" + o + "»"; }
}
