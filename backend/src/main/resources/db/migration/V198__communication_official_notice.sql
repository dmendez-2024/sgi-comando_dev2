-- Comunicado Oficial (Comunicación → Redactar mensaje). Solo lo envían Presidencia, Gerencia General y Dirección Nacional
-- de Operaciones (sgi.communication.official-roles).
--   official           : el envío es un Comunicado Oficial.
--   blocking           : SGI Operador bloquea la app hasta que el empleado abra el PDF.
--   signature_required : al abrir el PDF el empleado debe firmarlo digitalmente.
-- Con blocking y signature_required, la app queda bloqueada hasta abrir el PDF Y firmarlo.
-- Las banderas se copian en cada fila de communication_chat_message para que el payload a SGI Operador no necesite join.
-- Nació como V197 en gromo-obsint; se renumeró a V198 porque sgiComandoDev ya usa V197 (visual_review_recompute_history).
-- Es idempotente: una base local que ya la aplicó como V197 puede volver a correrla sin error.
ALTER TABLE communication_message
    ADD COLUMN IF NOT EXISTS official           boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS blocking           boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS signature_required boolean NOT NULL DEFAULT false;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_communication_message_official') THEN
        ALTER TABLE communication_message
            ADD CONSTRAINT ck_communication_message_official CHECK (official OR (NOT blocking AND NOT signature_required));
    END IF;
END $$;

ALTER TABLE communication_chat_message
    ADD COLUMN IF NOT EXISTS official           boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS blocking           boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS signature_required boolean NOT NULL DEFAULT false;
