-- Flujo de sanciones acordado el 2026-11-20:
--  * Toda sanción aprobada (Leve, Media o Grave aprobada por Coordinador/Asistente) se puede impugnar 72 h.
--  * SGI la envía SOLO a SIC:DHO; CM Conmigo la lista desde DHO para que el agente impugne.
--  * El plazo de 72 h corre desde que DHO confirma REGISTRADA (impugnation_due_at se fija en ese aviso).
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

CREATE INDEX ix_sanction_impugnation_due ON sanction(instance_country_id, impugnation_due_at)
    WHERE status = 'REGISTERED' AND impugnation_due_at IS NOT NULL;

-- El historial admite las acciones nuevas (AUTO_FIRM, SYSTEM_DETECT) sin cambio de esquema.
