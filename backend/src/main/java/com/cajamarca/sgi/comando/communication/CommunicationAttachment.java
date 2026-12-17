package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;

/** Adjunto de Comunicación. El archivo vive en MinIO; aquí solo su referencia. */
@Entity
@Table(name = "communication_attachment")
public class CommunicationAttachment extends BaseEntity {
    public static final String IMAGE = "IMAGE", FILE = "FILE";
    public static final String COMANDO = "COMANDO", OPERATOR = "OPERATOR";
    public static final String UPLOADED = "UPLOADED", LINKED = "LINKED";

    @Column(name = "client_attachment_id", nullable = false) public UUID clientAttachmentId;
    @Column(name = "uploaded_by", nullable = false, length = 254) public String uploadedBy;
    @Column(name = "uploader_side", nullable = false, length = 10) public String uploaderSide;
    /** Adjunto de un envío de la web: lo comparten todos sus destinatarios. */
    @Column(name = "message_id") public UUID messageId;
    /** Adjunto de un mensaje del chat (respuesta del empleado o mensaje escrito en el chat abierto). */
    @Column(name = "chat_message_id") public UUID chatMessageId;
    @Column(nullable = false, length = 10) public String kind;
    @Column(name = "original_name", nullable = false, length = 200) public String originalName;
    @Column(name = "content_type", nullable = false, length = 100) public String contentType;
    @Column(name = "size_bytes", nullable = false) public long sizeBytes;
    @Column(nullable = false, length = 64) public String sha256;
    @Column(nullable = false, length = 63) public String bucket;
    @Column(name = "object_key", nullable = false, length = 300) public String objectKey;
    @Column(nullable = false, length = 10) public String status = UPLOADED;
    /**
     * PDF personalizado de un Comunicado Oficial (V249): la plantilla de la que salió. Está ligado al mensaje del
     * destinatario (chatMessageId) y reemplaza a la plantilla para él.
     */
    @Column(name = "personalized_from") public UUID personalizedFrom;
}
