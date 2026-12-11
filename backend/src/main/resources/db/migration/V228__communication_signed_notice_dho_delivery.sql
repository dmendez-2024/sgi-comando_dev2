-- Envío a SIC:DHO de la constancia electrónica de un Comunicado Oficial (PDF firmado), por persona_id.
-- El estado del envío vive en la misma fila de la acción del destinatario (communication_official_action):
--   dho_delivery_status  NULL = no aplica todavía (sin firma) · PENDING · SENT · FAILED
--   dho_event_id         id estable del envío (idempotencia ante DHO; no cambia entre reintentos)
-- Lo envía CommunicationDhoSignedWorker solo si SGI_COMMUNICATION_DHO_SIGNED_ENABLED=true.
ALTER TABLE communication_official_action
    ADD COLUMN dho_delivery_status  varchar(12) CHECK (dho_delivery_status IN ('PENDING', 'SENT', 'FAILED')),
    ADD COLUMN dho_event_id         uuid,
    ADD COLUMN dho_attempts         integer NOT NULL DEFAULT 0,
    ADD COLUMN dho_next_attempt_at  timestamptz,
    ADD COLUMN dho_last_http_status integer,
    ADD COLUMN dho_last_error       varchar(500),
    ADD COLUMN dho_sent_at          timestamptz;

CREATE INDEX ix_communication_official_action_dho_due
    ON communication_official_action (instance_country_id, dho_next_attempt_at)
    WHERE dho_delivery_status = 'PENDING';

-- Constancias firmadas antes de esta versión: quedan en cola para enviarse cuando se encienda el envío.
UPDATE communication_official_action
   SET dho_delivery_status = 'PENDING',
       dho_event_id        = gen_random_uuid(),
       dho_next_attempt_at = now()
 WHERE signed_at IS NOT NULL
   AND signed_event_id IS NOT NULL
   AND dho_delivery_status IS NULL;
