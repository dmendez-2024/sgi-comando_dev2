package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.communication.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.multipart.FileUpload;
import java.util.stream.Stream;

@ApplicationScoped
class PointChatActions {
    @Inject ClientPointQueries points;
    @Inject PointThreads threads;
    @Inject CommunicationConfig config;
    @Inject ClientMonitorDispatcher monitors;

    /** Vigencia de la URL firmada de un adjunto (IF17). */
    static final Duration ATTACHMENT_URL_TTL = Duration.ofMinutes(5);

    @Inject ClientMediaSigner signer;
    @Inject ResponsiblePhotoActions people;

    private record Target(ClientApiDto.ClientPoint point, boolean assignedMonitor) {}

    /**
     * Punto del alcance del usuario y {@code employee} responsable de él (coordinador, supervisor, monitor o su monitorista
     * asignado) o Agente con turno en el Punto en las 12 h anteriores o siguientes; si no, 404.
     */
    private Target target(ClientRequest r, UUID point, UUID employee) {
        if (!config.enabled()) throw ClientApiException.unavailable("Comunicación está deshabilitada.", 30);
        if (r.email() == null) throw ClientApiException.invalidParameter("X-User-Email", "Se requiere el correo de IDENT.");
        var p = points.points(r, null, point, new ClientParams.Paging(0, 1)).items().stream()
                .filter(it -> point.equals(it.id())).findFirst().orElseThrow(ClientApiException::notFound);
        var a = p.responsibles();
        // Monitorista asignado a este usuario en el cliente (IF16): con él se habla aunque no sea el monitorista fijo del Punto.
        boolean assignedMonitor = p.client() != null && employee.equals(monitors.current(r, p.client().id()));
        boolean responsible = a != null && Stream.of(a.coordinator(), a.supervisor(), a.monitor())
                .anyMatch(person -> person != null && employee.equals(person.employeeId()));
        // Agente del Punto: el mensaje le llega en la app Operador (no es "web").
        if (p.company() == null || (!assignedMonitor && !responsible && !people.agentOfPoint(r, point, employee)))
            throw ClientApiException.notFound();
        return new Target(p, assignedMonitor);
    }

    /** IF17: sube adjuntos para un mensaje a {@code employee}. Multipart igual al de Comunicación (metadata + files). */
    @Transactional
    public Object upload(ClientRequest r, UUID point, UUID employee, String key, String metadata, List<FileUpload> files) {
        target(r, point, employee);
        try {
            return threads.upload(r.tenant(), r.email(), metadata, key, files);
        } catch (jakarta.ws.rs.BadRequestException e) {
            throw ClientApiException.invalidParameter("files", e.getMessage());
        }
    }

    /** IF17: URL firmada (5 min) de un adjunto de la conversación del usuario con {@code employee}. */
    @Transactional
    public Object attachmentUrl(ClientRequest r, UUID point, UUID employee, UUID attachment) {
        target(r, point, employee);
        CommunicationAttachment a;
        try {
            a = threads.ownerAttachment(r.tenant(), r.email(), employee, attachment);
        } catch (jakarta.ws.rs.NotFoundException e) {
            throw ClientApiException.notFound();
        }
        Instant expires = Instant.now().plus(ATTACHMENT_URL_TTL);
        return new AttachmentUrl(a.id, signer.url(ClientMediaSigner.COMMUNICATION_ATTACHMENT, a.id, r.subject(), expires), expires,
                a.contentType, a.originalName, a.sizeBytes);
    }

    /** Ventana máxima hacia atrás de {@link #conversations}: el CCC pide las del día. */
    static final Duration MAX_CONVERSATIONS_WINDOW = Duration.ofDays(7);

    /**
     * IF10: personas con las que el usuario chateó en el Punto desde {@code since} (por omisión, las últimas 24 h; como
     * mucho 7 días). El Punto debe estar en su alcance; la lista no revela nada fuera de sus propias conversaciones.
     */
    @Transactional
    public Object conversations(ClientRequest r, UUID point, Instant since) {
        if (!config.enabled()) throw ClientApiException.unavailable("Comunicación está deshabilitada.", 30);
        if (r.email() == null) throw ClientApiException.invalidParameter("X-User-Email", "Se requiere el correo de IDENT.");
        points.points(r, null, point, new ClientParams.Paging(0, 1)).items().stream()
                .filter(it -> point.equals(it.id())).findFirst().orElseThrow(ClientApiException::notFound);
        Instant now = Instant.now();
        if (since != null && (since.isAfter(now) || since.isBefore(now.minus(MAX_CONVERSATIONS_WINDOW))))
            throw ClientApiException.invalidParameter("since", "Debe estar entre los últimos 7 días y ahora.");
        Instant from = since == null ? now.minus(Duration.ofHours(24)) : since;
        return new Conversations(threads.ownerConversations(r.tenant(), r.email(), point, from));
    }

    public record Conversations(List<PointThreads.Conversation> items) {}

    public record AttachmentUrl(UUID attachmentId, String url, Instant expiresAt, String contentType, String originalName, long size) {}

    @Transactional
    public Object run(ClientRequest r, UUID point, UUID employee, UUID before, String key, PointThreads.Send body, boolean write) {
        Target t = target(r, point, employee);
        var p = t.point();
        var a = p.responsibles();
        boolean assignedMonitor = t.assignedMonitor();
        if (!write) return threads.ownerHistory(r.tenant(), r.email(), employee, before);
        if (body == null || !body.valid(key)) throw ClientApiException.invalidParameter("message", "Mensaje o clave inválida.");
        boolean web = assignedMonitor || (a != null && ((a.coordinator() != null && employee.equals(a.coordinator().employeeId()))
                || (a.monitor() != null && employee.equals(a.monitor().employeeId()))));
        Long persona;
        try { persona = r.personaId() == null ? null : Long.valueOf(r.personaId()); }
        catch (NumberFormatException e) { throw ClientApiException.invalidParameter("X-User-Persona-Id", "Identificador inválido."); }
        var sender = new CommunicationSender.Sender(r.email(), persona, r.email(), r.role());
        try {
            return threads.send(r.tenant(), sender, p.company().id(), p.client().id(), point, p.name(), employee, web, body);
        } catch (jakarta.ws.rs.NotFoundException missing) {
            throw ClientApiException.notFound();
        } catch (jakarta.ws.rs.BadRequestException invalid) {
            throw ClientApiException.invalidParameter("attachmentIds", invalid.getMessage());
        }
    }
}
