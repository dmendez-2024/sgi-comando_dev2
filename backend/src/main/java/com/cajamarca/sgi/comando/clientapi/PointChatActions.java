package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.communication.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.UUID;
import java.util.stream.Stream;

@ApplicationScoped
class PointChatActions {
    @Inject ClientPointQueries points;
    @Inject PointThreads threads;
    @Inject CommunicationConfig config;
    @Inject ClientMonitorDispatcher monitors;

    @Transactional
    public Object run(ClientRequest r, UUID point, UUID employee, UUID before, String key, PointThreads.Send body, boolean write) {
        if (!config.enabled()) throw ClientApiException.unavailable("Comunicación está deshabilitada.", 30);
        if (r.email() == null) throw ClientApiException.invalidParameter("X-User-Email", "Se requiere el correo de IDENT.");
        var p = points.points(r, null, point, new ClientParams.Paging(0, 1)).items().stream()
                .filter(it -> point.equals(it.id())).findFirst().orElseThrow(ClientApiException::notFound);
        var a = p.responsibles();
        // Monitorista asignado a este usuario en el cliente (IF16): con él se habla aunque no sea el monitorista fijo del Punto.
        boolean assignedMonitor = p.client() != null && employee.equals(monitors.current(r, p.client().id()));
        if (p.company() == null || (!assignedMonitor && (a == null || Stream.of(a.coordinator(), a.supervisor(), a.monitor())
                .noneMatch(person -> person != null && employee.equals(person.employeeId()))))) throw ClientApiException.notFound();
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
        }
    }
}
