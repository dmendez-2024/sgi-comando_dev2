-- Flujo de sanciones acordado el 2026-11-20:
--  * Toda sanción aprobada (Leve, Media o Grave aprobada por Coordinador/Asistente) se puede impugnar
--    durante el plazo configurado (sanction.impugnation_window_hours, 72 h por defecto).
--  * SGI la envía SOLO a SIC:DHO; CM Conmigo la lista desde DHO para que el agente impugne.
--  * El plazo corre desde que DHO confirma REGISTRADA (impugnation_due_at se fija en ese aviso).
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

-- Ajustes de los procesos automáticos de sanciones, solo por base (SanctionSettings), por instancia:
--   sanction.impugnation_window_hours     '72'     plazo para impugnar desde el aviso REGISTRADA de DHO (1–720)
--   sanction.auto_firm.enabled            'true'   firme sola al vencer el plazo sin impugnación
--   sanction.auto_firm.interval_seconds   '300'    cada cuánto revisa vencimientos (30–86400)
--   sanction.auto_firm.batch_size         '50'     sanciones que deja firmes por revisión (1–500)
--   sanction.system.enabled               'false'  sanciones por patrulla no ejecutada / consigna no cumplida
--   sanction.system.interval_seconds      '120'    cada cuánto busca faltas nuevas (30–86400)
--   sanction.system.batch_size            '50'     faltas que convierte en sanción por revisión (1–500)
--   sanction.system.lookback_hours        '48'     antigüedad máxima de las faltas que toma (1–720)
--   sanction.system.patrol_severity       'LOW'    LOW | MEDIUM | HIGH (HIGH pasa antes por Novedades)
--   sanction.system.consignment_severity  'LOW'    LOW | MEDIUM | HIGH
--   sanction.system.zone                  'America/Guayaquil'  zona de la hora escrita en la descripción
-- Un valor fuera de rango o ilegible usa el de esta lista (con aviso en el log). Se leen en cada ciclo, sin reiniciar.
-- Para cambiarlos en un ambiente:
--   UPDATE operational_setting SET setting_value='<valor>', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='<clave>';
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, s.setting_key, s.setting_value, 'flyway', now()
FROM instance_country_context c
CROSS JOIN (VALUES ('sanction.impugnation_window_hours', '72'),
                   ('sanction.auto_firm.enabled', 'true'),
                   ('sanction.auto_firm.interval_seconds', '300'),
                   ('sanction.auto_firm.batch_size', '50'),
                   ('sanction.system.enabled', 'false'),
                   ('sanction.system.interval_seconds', '120'),
                   ('sanction.system.batch_size', '50'),
                   ('sanction.system.lookback_hours', '48'),
                   ('sanction.system.patrol_severity', 'LOW'),
                   ('sanction.system.consignment_severity', 'LOW'),
                   ('sanction.system.zone', 'America/Guayaquil')) AS s(setting_key, setting_value)
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
