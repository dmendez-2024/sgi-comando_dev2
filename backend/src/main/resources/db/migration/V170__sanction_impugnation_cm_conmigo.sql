-- Flujo de sanciones acordado el 2026-11-20:
--  * Toda sanción aprobada (Leve, Media o Grave aprobada por Coordinador/Asistente) se puede impugnar 72 h.
--  * Al aprobarse sale EN PARALELO a SIC:DHO (queda en espera) y a CM Conmigo (tarea para que el agente impugne).
--  * Sin impugnación dentro del plazo, SGI la deja FIRME sola; RRHH solo actúa si hay impugnación.
--  * Las faltas que detecta el sistema (patrulla no ejecutada, consigna no cumplida) entran con origen SYSTEM.

-- La Grave ya no es "no impugnable".
ALTER TABLE sanction DROP CONSTRAINT ck_sanction_impugnation;
UPDATE sanction SET impugnable = true WHERE NOT impugnable AND status = 'PENDING_APPROVAL';

ALTER TABLE sanction DROP CONSTRAINT ck_sanction_origin;
ALTER TABLE sanction ADD CONSTRAINT ck_sanction_origin CHECK (origin_type IN ('SUPERVISION','INCIDENT','SYSTEM'));

-- Qué detectó el sistema (solo origen SYSTEM): PATROL_OMISSION | CONSIGNMENT_NOT_DONE.
ALTER TABLE sanction ADD COLUMN origin_detail varchar(40);
ALTER TABLE sanction ADD CONSTRAINT ck_sanction_origin_detail CHECK (
    (origin_type = 'SYSTEM' AND origin_detail IN ('PATROL_OMISSION','CONSIGNMENT_NOT_DONE'))
    OR (origin_type <> 'SYSTEM' AND origin_detail IS NULL));

-- Momento en que quedó firme (vencimiento del plazo o aviso de DHO).
ALTER TABLE sanction ADD COLUMN firm_at timestamptz;

-- Envío a CM Conmigo, independiente del envío a DHO.
ALTER TABLE sanction ADD COLUMN cm_delivery_status varchar(20) NOT NULL DEFAULT 'NOT_REQUIRED';
ALTER TABLE sanction ADD COLUMN cm_delivery_event_id uuid;
ALTER TABLE sanction ADD COLUMN cm_delivery_attempts integer NOT NULL DEFAULT 0;
ALTER TABLE sanction ADD COLUMN cm_delivery_next_attempt_at timestamptz;
ALTER TABLE sanction ADD COLUMN cm_delivery_sent_at timestamptz;
ALTER TABLE sanction ADD COLUMN cm_delivery_last_http_status integer;
ALTER TABLE sanction ADD COLUMN cm_delivery_last_error varchar(500);
ALTER TABLE sanction ADD COLUMN cm_task_id varchar(120);
ALTER TABLE sanction ADD CONSTRAINT ck_sanction_cm_delivery_status
    CHECK (cm_delivery_status IN ('NOT_REQUIRED','PENDING','SENT','FAILED'));
ALTER TABLE sanction ADD CONSTRAINT ck_sanction_cm_delivery_attempts CHECK (cm_delivery_attempts >= 0);

CREATE INDEX ix_sanction_cm_delivery_pending ON sanction(instance_country_id, cm_delivery_next_attempt_at)
    WHERE cm_delivery_status = 'PENDING';
CREATE UNIQUE INDEX ux_sanction_cm_delivery_event ON sanction(cm_delivery_event_id) WHERE cm_delivery_event_id IS NOT NULL;
CREATE INDEX ix_sanction_impugnation_due ON sanction(instance_country_id, impugnation_due_at)
    WHERE status IN ('APPROVED','REGISTERED');

-- El historial admite las acciones nuevas (AUTO_FIRM, SYSTEM_DETECT) sin cambio de esquema.
