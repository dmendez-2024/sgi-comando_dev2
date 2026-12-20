package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Envío hecho desde la pantalla Comunicación de la web: una fila por cada "Enviar". */
@Entity
@Table(name = "communication_message")
public class CommunicationMessage extends BaseEntity {
    public static final int TEXT_MAX = 500;
    public static final String ONE_WAY = "ONE_WAY", TWO_WAY = "TWO_WAY";
    public static final String TARGET_ALL = "ALL", TARGET_FILTER = "FILTER", TARGET_AGENTS = "AGENTS", TARGET_CONVERSATION = "CONVERSATION";

    @Column(name = "company_id", nullable = false) public UUID companyId;
    @Column(nullable = false, length = 10) public String mode;
    @Column(nullable = false, length = 12) public String target;
    @Column(name = "filter_client_id") public UUID filterClientId;
    @Column(name = "filter_point_id") public UUID filterPointId;
    @Column(name = "filter_post_id") public UUID filterPostId;
    @Column(length = TEXT_MAX) public String text;
    @Column(name = "sender_username", nullable = false, length = 254) public String senderUsername;
    @Column(name = "sender_persona_id") public Long senderPersonaId;
    @Column(name = "sender_name", length = 200) public String senderName;
    @Column(name = "sender_role", length = 120) public String senderRole;
    @Column(name = "client_request_id", nullable = false) public UUID clientRequestId;
    @Column(name = "recipients_total", nullable = false) public int recipientsTotal;
    @Column(name = "delivery_status", nullable = false, length = 20) public String deliveryStatus;
    @Column(name = "sent_at", nullable = false) public Instant sentAt;
    /** Comunicado Oficial (V198): solo sgi.communication.official-roles. blocking y signatureRequired exigen official. */
    @Column(nullable = false) public boolean official;
    /** SGI Operador bloquea la app hasta que el empleado abra el PDF. */
    @Column(nullable = false) public boolean blocking;
    /** Al abrir el PDF el empleado debe firmarlo digitalmente. */
    @Column(name = "signature_required", nullable = false) public boolean signatureRequired;
    /**
     * Llenado automático de datos del colaborador (V249): el PDF subido es la plantilla y cada destinatario recibe su copia
     * con sus datos en estas posiciones (JSON de PdfFieldFiller.Field). null = el PDF va igual para todos.
     */
    @Column(name = "pdf_template_attachment_id") public UUID pdfTemplateAttachmentId;
    @Column(name = "pdf_fields_json", columnDefinition = "text") public String pdfFieldsJson;
}
