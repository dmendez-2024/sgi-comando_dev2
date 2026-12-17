-- COM-03 · Mensajes pregrabados al agente desde el caso de la Consola, y su trazabilidad.
--
-- 1) Cuatro mensajes por tipo de consigna en el catálogo de textos prearmados del país (mismo usuario reservado
--    'sgi-catalogo' que V223): AGENT_RELIEF (relevo operativo), AGENT_PATROL (patrulla operativa),
--    AGENT_ACCESS (control de accesos) y AGENT_ADHOC (consigna ad hoc). Son borradores para aprobación de
--    Gerencia: se editan desde «Administrar» sin tocar código. No pisa un texto que ya exista.
-- 2) console_case_message: qué mensaje se envió a qué agente desde qué caso, quién y cuándo. El envío en sí es
--    un mensaje bidireccional de Comunicación (communication_message), con su entrega y lectura.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_console_quick_phrase_kind') THEN
        ALTER TABLE console_quick_phrase DROP CONSTRAINT ck_console_quick_phrase_kind;
    END IF;
    ALTER TABLE console_quick_phrase ADD CONSTRAINT ck_console_quick_phrase_kind
        CHECK (kind IN ('CONFIRM', 'DISMISS', 'PATROL_CONFIRM', 'PATROL_DISMISS', 'PANIC', 'DURESS',
                        'AGENT_RELIEF', 'AGENT_PATROL', 'AGENT_ACCESS', 'AGENT_ADHOC'));
END $$;

INSERT INTO console_quick_phrase(id, instance_country_id, username, kind, body, position, created_at)
SELECT gen_random_uuid(), c.instance_country_id, 'sgi-catalogo', t.kind, t.body, t.position, now()
  FROM instance_country_context c
  CROSS JOIN (VALUES
    ('AGENT_RELIEF', 0, 'Centro de Monitoreo: su relevo no registra en el sistema. Regístrelo ahora en la app SGI Operador con las fotos solicitadas.'),
    ('AGENT_RELIEF', 1, 'Centro de Monitoreo: las fotos de su relevo no cumplen el estándar. Repita la captura con buena luz y el encuadre indicado.'),
    ('AGENT_RELIEF', 2, 'Centro de Monitoreo: su relevo se registró fuera de hora. Recuerde presentarse y registrarlo antes del inicio del turno.'),
    ('AGENT_RELIEF', 3, 'Centro de Monitoreo: falta el inventario del puesto en su relevo. Complételo en la app y reporte cualquier faltante.'),
    ('AGENT_PATROL', 0, 'Centro de Monitoreo: su patrulla programada no registra ejecución. Iníciela ahora y registre cada hito en la app.'),
    ('AGENT_PATROL', 1, 'Centro de Monitoreo: su patrulla quedó incompleta. Complete los hitos pendientes y registre la evidencia de cada uno.'),
    ('AGENT_PATROL', 2, 'Centro de Monitoreo: las fotos de algunos hitos no cumplen el estándar. Repítalas con buena iluminación y el encuadre indicado.'),
    ('AGENT_PATROL', 3, 'Centro de Monitoreo: confirme por este medio si existe alguna novedad que le impida realizar la patrulla.'),
    ('AGENT_ACCESS', 0, 'Centro de Monitoreo: registre en la bitácora cada ingreso y salida con los documentos y fotos que solicita la app.'),
    ('AGENT_ACCESS', 1, 'Centro de Monitoreo: el documento registrado no es legible o no corresponde. Vuelva a capturarlo completo y con buena luz.'),
    ('AGENT_ACCESS', 2, 'Centro de Monitoreo: falta registrar la salida de un visitante. Verifique y complete el registro en la bitácora.'),
    ('AGENT_ACCESS', 3, 'Centro de Monitoreo: recuerde validar la identidad y la autorización de cada visitante antes de permitir su ingreso.'),
    ('AGENT_ADHOC', 0, 'Centro de Monitoreo: tiene una consigna pendiente en su turno. Revísela en la app y regístrela al cumplirla.'),
    ('AGENT_ADHOC', 1, 'Centro de Monitoreo: la consigna quedó cumplida parcialmente. Complete lo pendiente y registre la evidencia.'),
    ('AGENT_ADHOC', 2, 'Centro de Monitoreo: la evidencia de la consigna no cumple el estándar. Repita la captura con el encuadre indicado.'),
    ('AGENT_ADHOC', 3, 'Centro de Monitoreo: confirme por este medio si existe alguna novedad que le impida cumplir la consigna.')
  ) AS t(kind, position, body)
ON CONFLICT (instance_country_id, username, kind, lower(body)) DO NOTHING;

CREATE TABLE IF NOT EXISTS console_case_message (
    id                       uuid PRIMARY KEY,
    instance_country_id      uuid         NOT NULL,
    -- Identificador del caso en la Consola (visint:<revisión>, noncompliance:<TIPO:id>, execution:<TIPO:id>).
    case_id                  varchar(160) NOT NULL,
    communication_message_id uuid         NOT NULL,
    employee_id              uuid         NOT NULL,
    phrase_kind              varchar(24),
    text                     varchar(1000) NOT NULL,
    sent_by                  varchar(254) NOT NULL,
    sent_by_role             varchar(80),
    sent_at                  timestamp with time zone NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_console_case_message_case ON console_case_message(instance_country_id, case_id, sent_at);
