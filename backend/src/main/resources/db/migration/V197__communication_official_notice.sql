-- Comunicado Oficial (Comunicación → Redactar mensaje). Solo lo envían Presidencia, Gerencia General y Dirección Nacional
-- de Operaciones (sgi.communication.official-roles).
--   official           : el envío es un Comunicado Oficial.
--   blocking           : SGI Operador bloquea la app hasta que el empleado abra el PDF.
--   signature_required : al abrir el PDF el empleado debe firmarlo digitalmente.
-- Con blocking y signature_required, la app queda bloqueada hasta abrir el PDF Y firmarlo.
-- Las banderas se copian en cada fila de communication_chat_message para que el payload a SGI Operador no necesite join.
ALTER TABLE communication_message
    ADD COLUMN official           boolean NOT NULL DEFAULT false,
    ADD COLUMN blocking           boolean NOT NULL DEFAULT false,
    ADD COLUMN signature_required boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT ck_communication_message_official CHECK (official OR (NOT blocking AND NOT signature_required));

ALTER TABLE communication_chat_message
    ADD COLUMN official           boolean NOT NULL DEFAULT false,
    ADD COLUMN blocking           boolean NOT NULL DEFAULT false,
    ADD COLUMN signature_required boolean NOT NULL DEFAULT false;
