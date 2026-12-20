-- Comunicado Oficial con llenado automático de datos del colaborador.
-- El PDF subido queda como plantilla del envío (communication_message.pdf_template_attachment_id) y los campos con su
-- posición en pdf_fields_json. Cada destinatario recibe su copia personalizada: un communication_attachment ligado a su
-- mensaje (chat_message_id) con personalized_from = la plantilla. Una sola copia por mensaje.
ALTER TABLE communication_message ADD COLUMN IF NOT EXISTS pdf_template_attachment_id uuid;
ALTER TABLE communication_message ADD COLUMN IF NOT EXISTS pdf_fields_json text;
ALTER TABLE communication_attachment ADD COLUMN IF NOT EXISTS personalized_from uuid;
CREATE UNIQUE INDEX IF NOT EXISTS ux_communication_attachment_personalized
    ON communication_attachment (chat_message_id) WHERE personalized_from IS NOT NULL;
