package com.cajamarca.sgi.comando.communication;

import java.util.Map;
import java.util.UUID;

/** Eventos CDI de Comunicación; se observan solo después de confirmar la transacción (AFTER_SUCCESS). */
public final class CommunicationEvents {
    private CommunicationEvents() {}

    /** Hay mensajes salientes nuevos en la cola: despertar el despacho. */
    public record Queued(UUID messageId) {}

    /** Aviso sin push al canal del empleado (com.leido, com.conversacion). Mejor esfuerzo. */
    public record AgentNotice(long personaId, String event, Map<String, Object> payload) {}
}
