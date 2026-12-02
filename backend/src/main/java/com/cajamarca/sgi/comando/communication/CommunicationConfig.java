package com.cajamarca.sgi.comando.communication;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.util.Set;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Configuración de Comunicación con agentes (sgi.communication.*). El socket y el push usan sgi.socket.* y sgi.push.*. */
@ApplicationScoped
public class CommunicationConfig {
    @ConfigProperty(name = "sgi.communication.enabled", defaultValue = "false") boolean enabled;
    @ConfigProperty(name = "sgi.communication.event", defaultValue = "com.mensaje") String event;
    @ConfigProperty(name = "sgi.communication.read-event", defaultValue = "com.leido") String readEvent;
    @ConfigProperty(name = "sgi.communication.conversation-event", defaultValue = "com.conversacion") String conversationEvent;
    @ConfigProperty(name = "sgi.communication.dispatch-batch-size", defaultValue = "50") int batchSize;
    @ConfigProperty(name = "sgi.communication.max-recipients", defaultValue = "500") int maxRecipients;
    @ConfigProperty(name = "sgi.communication.socket-retry-ttl-hours", defaultValue = "24") long retryTtlHours;
    @ConfigProperty(name = "sgi.communication.push-ttl-hours", defaultValue = "24") long pushTtlHours;
    @ConfigProperty(name = "sgi.communication.operator-initial-sync-days", defaultValue = "7") long initialSyncDays;
    @ConfigProperty(name = "sgi.communication.orphan-attachment-hours", defaultValue = "24") long orphanHours;
    @ConfigProperty(name = "sgi.communication.attachments.max-files", defaultValue = "5") int maxFiles;
    @ConfigProperty(name = "sgi.communication.attachments.max-image-mb", defaultValue = "5") long maxImageMb;
    @ConfigProperty(name = "sgi.communication.attachments.max-file-mb", defaultValue = "20") long maxFileMb;
    /** Roles (cargos de IDENT) que pueden enviar mensajes unidireccionales (anónimos). */
    @ConfigProperty(name = "sgi.communication.one-way-roles", defaultValue = "PRESIDENTE,GERENCIA_GENERAL") java.util.List<String> oneWayRoles;
    /**
     * Roles que pueden enviar un Comunicado Oficial: los usuarios de DHO/IDENT con cargo Presidente, Gerente General o
     * Director Nacional de Operaciones. Este último existe con dos códigos en el catálogo rbac (DIRECTOR_OPERACIONES_NACIONAL
     * y DIRECTOR_NACIONAL, mismo nombre); se aceptan los dos porque IDENT puede asignar cualquiera de ellos al cargo.
     */
    @ConfigProperty(name = "sgi.communication.official-roles",
        defaultValue = "PRESIDENTE,GERENCIA_GENERAL,DIRECTOR_OPERACIONES_NACIONAL,DIRECTOR_NACIONAL") java.util.List<String> officialRoles;

    public static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    public static final String PDF = "application/pdf";
    public static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    public static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    public static final Set<String> FILE_TYPES = Set.of(PDF, DOCX, XLSX);

    public boolean enabled() { return enabled; }
    public String event() { return event; }
    public String readEvent() { return readEvent; }
    public String conversationEvent() { return conversationEvent; }
    public int dispatchBatchSize() { return Math.max(1, Math.min(500, batchSize)); }
    public int maxRecipients() { return Math.max(1, maxRecipients); }
    public Duration socketRetryTtl() { return Duration.ofHours(Math.max(1, retryTtlHours)); }
    public Duration pushTtl() { return Duration.ofHours(Math.max(1, pushTtlHours)); }
    public Duration initialSync() { return Duration.ofDays(Math.max(1, initialSyncDays)); }
    public Duration orphanAttachmentAge() { return Duration.ofHours(Math.max(1, orphanHours)); }
    public int maxFiles() { return Math.max(1, maxFiles); }
    public long maxImageBytes() { return Math.max(1, maxImageMb) * 1024 * 1024; }
    public long maxFileBytes() { return Math.max(1, maxFileMb) * 1024 * 1024; }
    public Set<String> oneWayRoles() {
        if (oneWayRoles == null) return Set.of("PRESIDENTE", "GERENCIA_GENERAL");
        return oneWayRoles.stream().map(String::trim).filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    public Set<String> officialRoles() {
        if (officialRoles == null) return Set.of("PRESIDENTE", "GERENCIA_GENERAL", "DIRECTOR_OPERACIONES_NACIONAL", "DIRECTOR_NACIONAL");
        return officialRoles.stream().map(String::trim).filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
