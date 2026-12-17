package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.storage.Digests;
import com.cajamarca.sgi.comando.storage.ImageSniffer;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.BadRequestException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Pattern;
import org.jboss.logging.Logger;
import org.jboss.resteasy.reactive.multipart.FileUpload;

/**
 * Adjuntos de Comunicación guardados en MinIO. Contrato multipart igual al de evidencias: parte "metadata" (JSON como
 * texto) y partes "files" nombradas &lt;clientAttachmentId&gt;.&lt;ext&gt;, emparejadas por nombre. El tipo real se detecta
 * por los bytes (no se confía en el Content-Type ni en la extensión) y el sha256 se recalcula. La clave del objeto no
 * lleva datos del remitente (anonimato de los mensajes unidireccionales).
 */
@ApplicationScoped
public class CommunicationAttachments {
    private static final Logger LOG = Logger.getLogger(CommunicationAttachments.class);
    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{64}$");

    @Inject EntityManager em;
    @Inject StorageService storage;
    @Inject CommunicationConfig config;
    @Inject ObjectMapper mapper;
    @Inject CommunicationOfficialPdf officialPdf;

    public record Item(UUID clientAttachmentId, String originalName, String sha256) {}
    public record Metadata(UUID uploadBatchId, UUID companyId, List<Item> items) {}
    public record View(UUID attachmentId, UUID clientAttachmentId, String kind, String contentType, long size, String originalName) {
        static View of(CommunicationAttachment a) {
            return new View(a.id, a.clientAttachmentId, a.kind, a.contentType, a.sizeBytes, a.originalName);
        }
    }

    public Metadata parse(String json) {
        if (json == null || json.isBlank()) throw new BadRequestException("Metadatos inválidos: el campo metadata es obligatorio");
        try {
            JsonNode n = mapper.readTree(json);
            List<Item> items = new ArrayList<>();
            for (JsonNode i : n.path("items")) items.add(new Item(uuid(i, "clientAttachmentId"), text(i, "originalName"), text(i, "sha256")));
            UUID company = n.hasNonNull("companyId") ? UUID.fromString(n.path("companyId").asText()) : null;
            return new Metadata(uuid(n, "uploadBatchId"), company, items);
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            throw new BadRequestException("Metadatos inválidos: JSON mal formado");
        }
    }

    /**
     * Valida y guarda en MinIO. Idempotente: un reintento con los mismos clientAttachmentId devuelve los ya guardados.
     * Requiere transacción.
     */
    public List<View> upload(UUID tenant, String side, String uploadedBy, Metadata m, String idempotencyKey, List<FileUpload> files) {
        if (m.uploadBatchId() == null || idempotencyKey == null || !m.uploadBatchId().toString().equals(idempotencyKey.trim()))
            throw new BadRequestException("Idempotency-Key debe coincidir con uploadBatchId");
        if (m.items().isEmpty() || m.items().size() > config.maxFiles())
            throw new BadRequestException("Se admiten entre 1 y " + config.maxFiles() + " adjuntos por envío");
        List<FileUpload> uploads = files == null ? List.of() : files;
        Map<String, FileUpload> byName = new HashMap<>();
        for (FileUpload f : uploads) {
            String name = f.fileName() == null ? "" : f.fileName();
            int dot = name.lastIndexOf('.');
            if (byName.put((dot > 0 ? name.substring(0, dot) : name).toLowerCase(Locale.ROOT), f) != null)
                throw new BadRequestException("Archivos duplicados");
        }
        List<View> out = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (Item it : m.items()) {
            if (!seen.add(it.clientAttachmentId())) throw new BadRequestException("clientAttachmentId duplicado");
            CommunicationAttachment existing = CommunicationAttachment.<CommunicationAttachment>find(
                "instanceCountryId=?1 and uploadedBy=?2 and clientAttachmentId=?3", tenant, uploadedBy, it.clientAttachmentId()).firstResult();
            if (existing != null) { out.add(View.of(existing)); continue; }
            FileUpload f = byName.get(it.clientAttachmentId().toString());
            if (f == null) throw new BadRequestException("Falta el archivo " + it.clientAttachmentId());
            if (it.sha256() == null || !SHA.matcher(it.sha256()).matches()) throw new BadRequestException("sha256 inválido");
            out.add(View.of(store(tenant, side, uploadedBy, it, f)));
        }
        return out;
    }

    private CommunicationAttachment store(UUID tenant, String side, String uploadedBy, Item it, FileUpload f) {
        Path file = f.uploadedFile();
        String name = cleanName(it.originalName() != null ? it.originalName() : f.fileName());
        String contentType;
        String sha;
        try {
            contentType = detect(file, name);
            sha = Digests.sha256Hex(file);
        } catch (IOException e) {
            throw new BadRequestException("No se pudo leer el archivo " + name);
        }
        if (contentType == null) throw new BadRequestException("Tipo de archivo no permitido: " + name + ". Se aceptan JPG, PNG, WebP, PDF, DOCX y XLSX.");
        boolean image = CommunicationConfig.IMAGE_TYPES.contains(contentType);
        long max = image ? config.maxImageBytes() : config.maxFileBytes();
        if (f.size() <= 0 || f.size() > max) throw new BadRequestException("El archivo " + name + " supera el máximo de " + (max / 1024 / 1024) + " MB");
        if (!sha.equals(it.sha256())) throw new BadRequestException("El sha256 del archivo " + name + " no coincide");
        CommunicationAttachment a = new CommunicationAttachment();
        a.id = UUID.randomUUID();
        a.instanceCountryId = tenant;
        a.clientAttachmentId = it.clientAttachmentId();
        a.uploadedBy = uploadedBy;
        a.uploaderSide = side;
        a.kind = image ? CommunicationAttachment.IMAGE : CommunicationAttachment.FILE;
        a.originalName = name;
        a.contentType = contentType;
        a.sizeBytes = f.size();
        a.sha256 = sha;
        a.bucket = storage.communicationBucket();
        var date = Instant.now().atOffset(ZoneOffset.UTC);
        a.objectKey = "communication/%s/%04d/%02d/%s.%s".formatted(tenant, date.getYear(), date.getMonthValue(), a.id, extension(contentType));
        try (InputStream in = Files.newInputStream(file)) {
            storage.put(a.bucket, a.objectKey, in, f.size(), contentType);
        } catch (IOException e) {
            throw new BadRequestException("No se pudo leer el archivo " + name);
        }
        a.persist();
        return a;
    }

    /**
     * Vincula adjuntos ya subidos a un envío (messageId) o a un mensaje del chat (chatMessageId). Solo los del mismo
     * usuario y en UPLOADED; un reintento sobre el mismo destino es válido. Requiere transacción.
     */
    public List<CommunicationAttachment> link(UUID tenant, String uploadedBy, List<UUID> ids, UUID messageId, UUID chatMessageId) {
        if (ids == null || ids.isEmpty()) return List.of();
        Set<UUID> unique = new LinkedHashSet<>(ids);
        if (unique.contains(null)) throw new BadRequestException("Adjunto no válido");
        if (unique.size() > config.maxFiles()) throw new BadRequestException("Se admiten hasta " + config.maxFiles() + " adjuntos por mensaje");
        List<CommunicationAttachment> out = new ArrayList<>();
        for (UUID id : unique) {
            CommunicationAttachment a = CommunicationAttachment.<CommunicationAttachment>find(
                "id=?1 and instanceCountryId=?2 and uploadedBy=?3", id, tenant, uploadedBy).firstResult();
            if (a == null) throw new BadRequestException("Adjunto no encontrado: " + id);
            boolean sameTarget = Objects.equals(a.messageId, messageId) && Objects.equals(a.chatMessageId, chatMessageId);
            if (CommunicationAttachment.LINKED.equals(a.status) && !sameTarget) throw new BadRequestException("El adjunto ya pertenece a otro mensaje");
            a.messageId = messageId;
            a.chatMessageId = chatMessageId;
            a.status = CommunicationAttachment.LINKED;
            out.add(a);
        }
        return out;
    }

    /**
     * Adjuntos por mensaje del chat: los propios (chat_message_id) más los de su envío (message_id). En un Comunicado
     * Oficial con llenado automático, el destinatario ve su PDF personalizado en lugar de la plantilla (va primero: es el
     * officialDocumentId); si todavía no existe, se genera aquí. Requiere transacción.
     */
    public Map<UUID, List<View>> forChatMessages(Collection<CommunicationChatMessage> messages) {
        if (messages.isEmpty()) return Map.of();
        Set<UUID> chatIds = new HashSet<>(), sendIds = new HashSet<>();
        for (CommunicationChatMessage m : messages) { chatIds.add(m.id); if (m.messageId != null) sendIds.add(m.messageId); }
        List<CommunicationAttachment> rows = new ArrayList<>(CommunicationAttachment.<CommunicationAttachment>list(
            "status=?1 and chatMessageId in ?2 order by createdAt", CommunicationAttachment.LINKED, chatIds));
        if (!sendIds.isEmpty()) rows.addAll(CommunicationAttachment.<CommunicationAttachment>list(
            "status=?1 and messageId in ?2 and chatMessageId is null order by createdAt", CommunicationAttachment.LINKED, sendIds));
        Map<UUID, CommunicationMessage> templated = officialPdf.templated(sendIds);
        Map<UUID, List<View>> out = new HashMap<>();
        for (CommunicationChatMessage m : messages) {
            List<View> views = new ArrayList<>();
            CommunicationMessage send = m.messageId == null ? null : templated.get(m.messageId);
            boolean personal = send != null && m.outgoing();
            CommunicationAttachment own = null;
            for (CommunicationAttachment a : rows) {
                if (personal && a.id.equals(send.pdfTemplateAttachmentId)) continue;
                if (personal && m.id.equals(a.chatMessageId) && a.personalizedFrom != null) { own = a; continue; }
                if (m.id.equals(a.chatMessageId) || (a.chatMessageId == null && m.messageId != null && m.messageId.equals(a.messageId))) views.add(View.of(a));
            }
            if (personal) views.add(0, View.of(own != null ? own : officialPdf.ensure(m, send)));
            out.put(m.id, views);
        }
        return out;
    }

    public byte[] read(CommunicationAttachment a) { return storage.read(a.bucket, a.objectKey); }

    /** Borra de MinIO y de la base los adjuntos subidos que ningún mensaje usó. */
    @Scheduled(every = "1h", delayed = "10m", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void cleanupOrphans() {
        if (!config.enabled()) return;
        Instant cutoff = Instant.now().minus(config.orphanAttachmentAge());
        List<CommunicationAttachment> orphans = QuarkusTransaction.requiringNew().call(() -> CommunicationAttachment
            .<CommunicationAttachment>find("status=?1 and createdAt<?2", CommunicationAttachment.UPLOADED, cutoff).page(0, 200).list());
        for (CommunicationAttachment a : orphans) {
            try {
                storage.delete(a.bucket, a.objectKey);
                QuarkusTransaction.requiringNew().run(() -> CommunicationAttachment.delete("id=?1 and status=?2", a.id, CommunicationAttachment.UPLOADED));
            } catch (RuntimeException e) {
                LOG.debugf("Adjunto huérfano %s pendiente de limpieza", a.id);
            }
        }
    }

    /** Tipo real por los bytes: imágenes con ImageSniffer, PDF por %PDF y Office (ZIP) por la extensión del nombre. */
    static String detect(Path file, String name) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) { head = in.readNBytes(12); }
        String image = ImageSniffer.detect(head);
        if (image != null) return image;
        if (head.length >= 5 && head[0] == '%' && head[1] == 'P' && head[2] == 'D' && head[3] == 'F' && head[4] == '-') return CommunicationConfig.PDF;
        if (head.length >= 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".docx")) return CommunicationConfig.DOCX;
            if (lower.endsWith(".xlsx")) return CommunicationConfig.XLSX;
        }
        return null;
    }

    static String extension(String contentType) {
        return switch (contentType) {
            case CommunicationConfig.PDF -> "pdf";
            case CommunicationConfig.DOCX -> "docx";
            case CommunicationConfig.XLSX -> "xlsx";
            default -> ImageSniffer.extension(contentType);
        };
    }

    static String cleanName(String value) {
        String name = value == null ? "" : value.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").trim();
        if (name.isEmpty()) name = "adjunto";
        return name.length() <= 200 ? name : name.substring(name.length() - 200);
    }

    private static UUID uuid(JsonNode n, String key) {
        try { return UUID.fromString(n.path(key).asText()); }
        catch (Exception e) { throw new BadRequestException("Metadatos inválidos: " + key + " debe ser un UUID"); }
    }

    private static String text(JsonNode n, String key) { return n.hasNonNull(key) ? n.path(key).asText() : null; }
}
