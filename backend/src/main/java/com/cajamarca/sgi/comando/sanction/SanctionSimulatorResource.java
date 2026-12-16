package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.settings.SanctionSettings;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Simulador de sanciones para pruebas, SIN token (como /api/internal/visint/connectivity).
 * Solo responde si operational_setting 'sanction.simulator.enabled' = 'true' (por defecto 'false');
 * apagado responde 404 y no crea nada.
 *
 *   POST /api/internal/sanctions/simulator                 crea la sanción (y decide la Grave) y la envía a DHO
 *   GET  /api/internal/sanctions/simulator/{id}            estado, envío, avisos de DHO, vencimiento e historial
 *   POST /api/internal/sanctions/simulator/{id}/vencer     adelanta el plazo de impugnación y la deja firme
 *   POST /api/internal/sanctions/simulator/{id}/reenviar   vuelve a enviarla a DHO (mismo eventId)
 *
 * Usa el mismo camino que las sanciones reales (cola a SIC DHO, historial y auditoría) con actor
 * SGI:SIMULADOR y la descripción marcada "[PRUEBA]".
 */
@Path("/api/internal/sanctions/simulator")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@PermitAll
public class SanctionSimulatorResource {
    private static final Logger LOG = Logger.getLogger(SanctionSimulatorResource.class);

    @Inject TenantContext tenant;
    @Inject SanctionSettings settings;
    @Inject SanctionService sanctions;
    @Inject SanctionDeliveryWorker delivery;
    @Inject EntityManager em;

    public record SimulateRequest(
        Long personaId, String cedula, String criticidad, String origen, String detalleSistema,
        Long emisorPersonaId, UUID puestoId, String descripcion, String fechaHecho,
        String decisionGrave, Boolean enviarAhora
    ) {}

    @POST
    public Map<String, Object> simulate(SimulateRequest body) {
        UUID instance = requireEnabled();
        if (body == null) throw error(400, "BODY_REQUIRED", "Falta el cuerpo de la solicitud");
        try {
            SanctionSimulatorRules.requirePersona(body.personaId());
            String severity = SanctionSimulatorRules.severity(body.criticidad());
            String origin = SanctionSimulatorRules.origin(body.origen());
            String detail = SanctionSimulatorRules.systemDetail(origin, body.detalleSistema());
            Long emitter = SanctionSimulatorRules.emitter(origin, body.emisorPersonaId());
            String decision = SanctionSimulatorRules.graveDecision(severity, body.decisionGrave());
            String description = SanctionSimulatorRules.description(body.descripcion());
            Instant occurredAt = SanctionSimulatorRules.occurredAt(body.fechaHecho(), Instant.now());

            UUID id = QuarkusTransaction.requiringNew().call(() -> {
                EmployeeOperationalSnapshot agent = agent(instance, body.personaId(), body.cedula());
                PostEntity post = post(instance, body.puestoId(), agent.employeeId);
                SanctionEntity s = sanctions.createForSimulation(new SanctionService.SimulatedSanction(
                    instance, origin, detail, agent.employeeId, emitter, post.pointId, post.id,
                    severity, description, occurredAt));
                if (SanctionSimulatorRules.DECISION_APPROVE.equals(decision))
                    sanctions.approve(s, SanctionRules.SIMULATOR_ACTOR, SanctionRules.SIMULATOR_ROLE, null, null,
                        "Aprobada por el simulador de pruebas.");
                else if (SanctionSimulatorRules.DECISION_REJECT.equals(decision))
                    sanctions.reject(s, SanctionRules.SIMULATOR_ACTOR, SanctionRules.SIMULATOR_ROLE, null,
                        "Rechazada por el simulador de pruebas.");
                LOG.infof("sanction_simulated sanction=%s persona=%s severity=%s origin=%s decision=%s",
                    s.id, body.personaId(), severity, origin, decision);
                return s.id;
            });

            boolean sendNow = body.enviarAhora() == null || body.enviarAhora();
            String deliveryNote = sendNow ? send(id) : "No se pidió el envío inmediato; lo hará el proceso automático.";
            Map<String, Object> out = view(id);
            out.put("envioInmediato", deliveryNote);
            return out;
        } catch (SanctionSimulatorRules.InvalidRequest e) {
            throw error(400, e.code, e.getMessage());
        }
    }

    @GET
    @Path("/{id}")
    public Map<String, Object> status(@PathParam("id") UUID id) {
        requireEnabled();
        return view(id);
    }

    /** Adelanta el vencimiento y aplica la misma regla de firmeza que SanctionAutoFirmWorker. */
    @POST
    @Path("/{id}/vencer")
    public Map<String, Object> expire(@PathParam("id") UUID id) {
        UUID instance = requireEnabled();
        String note = QuarkusTransaction.requiringNew().call(() -> {
            SanctionEntity s = sanction(instance, id);
            if (!SanctionRules.REGISTERED.equals(s.status) || s.impugnationDueAt == null)
                throw error(409, "NOT_REGISTERED",
                    "Solo vence una sanción REGISTRADA por DHO (estado actual " + s.status + ")");
            Instant now = Instant.now();
            s.impugnationDueAt = now.minusSeconds(1);
            if (!SanctionRules.dueForAutoFirm(s.status, s.impugnationDueAt, now))
                return "El plazo se adelantó; la firmeza la aplicará el proceso automático.";
            sanctions.autoFirm(s, now);
            return "Plazo vencido: la sanción queda FIRME sin impugnación.";
        });
        Map<String, Object> out = view(id);
        out.put("resultado", note);
        return out;
    }

    /** Vuelve a dejarla pendiente con el mismo eventId (DHO no la duplica) y la envía. */
    @POST
    @Path("/{id}/reenviar")
    public Map<String, Object> resend(@PathParam("id") UUID id) {
        UUID instance = requireEnabled();
        QuarkusTransaction.requiringNew().run(() -> {
            SanctionEntity s = sanction(instance, id);
            if (s.deliveryEventId == null)
                throw error(409, "NOT_QUEUED", "La sanción no se envía a DHO (estado " + s.status + ")");
            if (SanctionRules.DELIVERY_SENT.equals(s.deliveryStatus))
                throw error(409, "ALREADY_SENT", "La sanción ya se envió a DHO");
            s.deliveryStatus = SanctionRules.DELIVERY_PENDING;
            s.deliveryNextAttemptAt = Instant.now();
            s.updatedAt = Instant.now();
        });
        String note = send(id);
        Map<String, Object> out = view(id);
        out.put("envioInmediato", note);
        return out;
    }

    private String send(UUID id) {
        if (!delivery.v2Enabled())
            return "La bandera sanction.dho_v2.enabled está apagada: la sanción queda en cola sin enviarse.";
        SanctionEntity s = delivery.deliverNow(id);
        if (s == null) return "Sanción no encontrada.";
        return switch (s.deliveryStatus) {
            case SanctionRules.DELIVERY_SENT -> "Enviada a DHO (dhoSanctionId " + s.dhoSanctionId + ").";
            case SanctionRules.DELIVERY_FAILED -> "DHO la rechazó: " + s.deliveryLastError + " (HTTP " + s.deliveryLastHttpStatus + ").";
            case SanctionRules.DELIVERY_PENDING -> "No se pudo enviar todavía: " + s.deliveryLastError + "; se reintenta sola.";
            default -> "No requiere envío a DHO (estado " + s.status + ").";
        };
    }

    private UUID requireEnabled() {
        UUID instance = tenant.instanceCountryId();
        if (!settings.simulatorEnabled(instance)) throw error(404, "SIMULATOR_DISABLED", "Simulador de sanciones apagado");
        return instance;
    }

    private EmployeeOperationalSnapshot agent(UUID instance, Long personaId, String cedula) {
        EmployeeOperationalSnapshot e = EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and personaId=?2", instance, personaId).firstResult();
        if (e == null) throw error(404, "AGENT_NOT_FOUND", "No hay empleado con personaId " + personaId + " en Comando");
        if (cedula != null && !cedula.isBlank() && !cedula.trim().equals(e.identificationNumber))
            throw error(400, "CEDULA_MISMATCH", "La cédula no corresponde al personaId " + personaId);
        return e;
    }

    /** puestoId si viene; si no, el puesto de la asignación del agente más cercana a ahora. */
    private PostEntity post(UUID instance, UUID postId, UUID employeeId) {
        UUID id = postId;
        if (id == null) {
            @SuppressWarnings("unchecked") List<Object> rows = em.createNativeQuery("""
                select o.post_id from operational_assignment a
                join shift_occurrence o on o.id=a.shift_occurrence_id
                where a.instance_country_id=:t and coalesce(a.actual_employee_id,a.employee_id)=:e and o.post_id is not null
                order by abs(extract(epoch from (o.starts_at-now()))) limit 1
                """).setParameter("t", instance).setParameter("e", employeeId).getResultList();
            if (rows.isEmpty())
                throw error(400, "POST_REQUIRED", "El agente no tiene asignaciones: envía puestoId");
            id = rows.getFirst() instanceof UUID u ? u : UUID.fromString(rows.getFirst().toString());
        }
        PostEntity p = PostEntity.findById(id);
        if (p == null) throw error(404, "POST_NOT_FOUND", "Puesto " + id + " no encontrado");
        return p;
    }

    private SanctionEntity sanction(UUID instance, UUID id) {
        SanctionEntity s = em.find(SanctionEntity.class, id, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if (s == null || !instance.equals(s.instanceCountryId))
            throw error(404, "SANCTION_NOT_FOUND", "Sanción " + id + " no encontrada");
        return s;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> view(UUID id) {
        return QuarkusTransaction.requiringNew().call(() -> {
            SanctionEntity s = SanctionEntity.findById(id);
            if (s == null || !s.instanceCountryId.equals(tenant.instanceCountryId()))
                throw error(404, "SANCTION_NOT_FOUND", "Sanción " + id + " no encontrada");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", s.id);
            out.put("estado", s.status);
            out.put("criticidad", s.severity);
            out.put("origen", s.originType);
            out.put("descripcion", s.description);
            out.put("personaId", s.personaId);
            out.put("employeeId", s.employeeId);
            out.put("pointId", s.pointId);
            out.put("postId", s.postId);
            out.put("fechaHecho", s.occurredAt);
            out.put("impugnable", s.impugnable);
            out.put("impugnacionVence", s.impugnationDueAt);
            out.put("firmeEn", s.firmAt);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("estado", s.deliveryStatus);
            d.put("eventId", s.deliveryEventId);
            d.put("intentos", s.deliveryAttempts);
            d.put("ultimoHttp", s.deliveryLastHttpStatus);
            d.put("ultimoError", s.deliveryLastError);
            d.put("enviadaEn", s.deliverySentAt);
            d.put("dhoSanctionId", s.dhoSanctionId);
            out.put("envioDho", d);
            List<Map<String, Object>> history = new ArrayList<>();
            for (Object[] r : (List<Object[]>) em.createNativeQuery("""
                    select action,previous_status,resulting_status,actor,actor_role,comment,created_at
                    from sanction_history where sanction_id=:id order by created_at,id
                    """).setParameter("id", id).getResultList()) {
                Map<String, Object> h = new LinkedHashMap<>();
                h.put("accion", r[0]);
                h.put("de", r[1]);
                h.put("a", r[2]);
                h.put("actor", r[3]);
                h.put("rol", r[4]);
                h.put("comentario", r[5]);
                h.put("en", r[6] == null ? null : r[6].toString());
                history.add(h);
            }
            out.put("historial", history);
            return out;
        });
    }

    private static WebApplicationException error(int status, String code, String message) {
        return new WebApplicationException(Response.status(status).type(MediaType.APPLICATION_JSON)
            .entity(Map.of("error", code, "message", message)).build());
    }
}
