package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.jboss.logging.Logger;

/**
 * PDF personalizado del Comunicado Oficial: el PDF subido queda como plantilla del envío y cada destinatario recibe su
 * copia con sus datos, ligada a su mensaje. La copia se genera al despachar el mensaje (CommunicationDispatcher) o, si
 * todavía no existe, la primera vez que alguien la pide (sincronización de SGI Operador, chat de Comando o firma). El
 * destinatario nunca ve la plantilla vacía y SGI Operador sigue usando el mismo officialDocumentId.
 */
@ApplicationScoped
public class CommunicationOfficialPdf {
    private static final Logger LOG = Logger.getLogger(CommunicationOfficialPdf.class);
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", Locale.of("es", "EC"));

    @Inject EntityManager em;
    @Inject StorageService storage;
    @Inject ObjectMapper mapper;

    /** Envíos (de los dados) que tienen llenado automático configurado. */
    Map<UUID, CommunicationMessage> templated(Collection<UUID> sendIds) {
        if (sendIds.isEmpty()) return Map.of();
        Map<UUID, CommunicationMessage> out = new HashMap<>();
        for (CommunicationMessage m : CommunicationMessage.<CommunicationMessage>list(
                "id in ?1 and pdfFieldsJson is not null and pdfTemplateAttachmentId is not null", sendIds))
            out.put(m.id, m);
        return out;
    }

    /** El PDF del destinatario; si todavía no existe, se genera ahora (con el mensaje bloqueado para no duplicarlo). */
    CommunicationAttachment ensure(CommunicationChatMessage row, CommunicationMessage send) {
        CommunicationAttachment existing = existing(row.id);
        if (existing != null) return existing;
        em.lock(row, LockModeType.PESSIMISTIC_WRITE);
        existing = existing(row.id);
        if (existing != null) return existing;
        CommunicationAttachment template = CommunicationAttachment.findById(send.pdfTemplateAttachmentId);
        if (template == null) throw new IllegalStateException("Plantilla del comunicado no encontrada: " + send.pdfTemplateAttachmentId);
        byte[] bytes = PdfFieldFiller.fill(storage.read(template.bucket, template.objectKey), fields(send.pdfFieldsJson),
            values(row.instanceCountryId, row.employeeId, send.sentAt));
        CommunicationAttachment a = new CommunicationAttachment();
        a.id = UUID.randomUUID();
        a.instanceCountryId = row.instanceCountryId;
        a.clientAttachmentId = UUID.randomUUID();
        a.uploadedBy = "SGI_COM";
        a.uploaderSide = CommunicationAttachment.COMANDO;
        a.chatMessageId = row.id;
        a.personalizedFrom = template.id;
        a.kind = CommunicationAttachment.FILE;
        a.originalName = template.originalName;
        a.contentType = CommunicationConfig.PDF;
        a.sizeBytes = bytes.length;
        a.sha256 = sha(bytes);
        a.bucket = storage.communicationBucket();
        a.objectKey = "communication/personalized/" + row.instanceCountryId + "/" + send.id + "/" + row.id + ".pdf";
        a.status = CommunicationAttachment.LINKED;
        storage.put(a.bucket, a.objectKey, bytes, a.contentType);
        a.persist();
        LOG.debugf("communication_personalized_pdf message=%s chat=%s", send.id, row.id);
        return a;
    }

    private CommunicationAttachment existing(UUID chatMessageId) {
        return CommunicationAttachment.<CommunicationAttachment>find("chatMessageId=?1 and personalizedFrom is not null", chatMessageId).firstResult();
    }

    /** Datos del colaborador para el PDF. Un dato que no hay queda vacío (no se escribe). */
    Map<String, String> values(UUID tenant, UUID employeeId, Instant issuedAt) {
        EmployeeOperationalSnapshot e = employeeId == null ? null : EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>find(
            "instanceCountryId=?1 and employeeId=?2", tenant, employeeId).firstResult();
        Map<String, String> v = new HashMap<>();
        v.put("ISSUE_DATE", LONG.format((issuedAt == null ? Instant.now() : issuedAt).atZone(ZONE)));
        if (e == null) return v;
        v.put("FULL_NAME", e.fullName);
        v.put("IDENTIFICATION", e.identificationNumber);
        v.put("ROLE", roleName(e.roleCode));
        v.put("EMPLOYMENT_START", e.employmentStartDate == null ? null : SHORT.format(e.employmentStartDate));
        Company company = e.companyId == null ? null : Company.findById(e.companyId);
        v.put("COMPANY", company == null ? null : company.name);
        return v;
    }

    /** Nombres de cargo que ya usa Comando (Asignaciones, Novedades, Subutilización). */
    private static final Map<String, String> ROLE_NAMES = Map.ofEntries(
        Map.entry("AGENTE_SEGURIDAD", "Agente de Seguridad"), Map.entry("SUPERVISOR_SEGURIDAD", "Supervisor de Seguridad"),
        Map.entry("ESCOLTA_SEGURIDAD", "Escolta de Seguridad"), Map.entry("ESCOLTA_LIDER", "Escolta Líder"),
        Map.entry("RESPONSABLE_PUNTO", "Responsable de Punto"), Map.entry("MONITOR", "Monitor"),
        Map.entry("COORDINADOR_COMPANIA", "Coordinador de Compañía"), Map.entry("ASISTENTE_COORDINACION", "Asistente de Operaciones"),
        Map.entry("DIRECTOR_OPERACIONES_NACIONAL", "Director Nacional de Operaciones"), Map.entry("DIRECTOR_NACIONAL", "Director Nacional de Operaciones"),
        Map.entry("DIRECTOR_ZONAL", "Director Zonal de Operaciones"), Map.entry("JEFE_REGIONAL", "Jefe Regional de Operaciones"));

    /** El cargo llega de SIC: DHO como código (AGENTE_SEGURIDAD); en el PDF va su nombre. Un código nuevo se escribe legible. */
    static String roleName(String code) {
        if (code == null || code.isBlank()) return null;
        String key = code.trim().toUpperCase(Locale.ROOT);
        String known = ROLE_NAMES.get(key);
        if (known != null) return known;
        if (!key.contains("_")) return code.trim();
        StringBuilder out = new StringBuilder();
        for (String part : key.toLowerCase(Locale.ROOT).split("_+")) {
            if (part.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return out.toString();
    }

    /** Valores de ejemplo para la vista previa sin colaborador elegido. */
    static Map<String, String> sample(Instant issuedAt) {
        Map<String, String> v = new HashMap<>();
        v.put("FULL_NAME", "Nombre completo");
        v.put("IDENTIFICATION", "0000000000");
        v.put("ROLE", "Cargo");
        v.put("EMPLOYMENT_START", SHORT.format(LocalDate.now(ZONE)));
        v.put("COMPANY", "Compañía");
        v.put("ISSUE_DATE", LONG.format(issuedAt.atZone(ZONE)));
        return v;
    }

    List<PdfFieldFiller.Field> fields(String json) {
        try { return mapper.readValue(json, new TypeReference<List<PdfFieldFiller.Field>>() {}); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Campos del comunicado ilegibles", e); }
    }

    /** Posición de la firma configurada en el envío; null si el envío no la tiene. */
    PdfIdentificationStamp.Placement signaturePosition(CommunicationMessage send) {
        return send == null || send.pdfFieldsJson == null ? null : PdfFieldFiller.signature(fields(send.pdfFieldsJson));
    }

    /** Posición de la firma por envío (solo los que la tienen), en una sola consulta. */
    Map<UUID, PdfIdentificationStamp.Placement> signaturePositions(Collection<CommunicationChatMessage> rows) {
        Set<UUID> sendIds = new HashSet<>();
        for (CommunicationChatMessage m : rows) if (m.signatureRequired && m.messageId != null) sendIds.add(m.messageId);
        Map<UUID, PdfIdentificationStamp.Placement> out = new HashMap<>();
        templated(sendIds).forEach((id, send) -> {
            PdfIdentificationStamp.Placement position = signaturePosition(send);
            if (position != null) out.put(id, position);
        });
        return out;
    }

    String json(List<PdfFieldFiller.Field> fields) {
        try { return mapper.writeValueAsString(fields); }
        catch (JsonProcessingException e) { throw new IllegalStateException("No se pudieron guardar los campos del comunicado", e); }
    }

    byte[] read(CommunicationAttachment a) { return storage.read(a.bucket, a.objectKey); }

    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception e) { throw new IllegalStateException("SHA-256 no disponible", e); }
    }
}
