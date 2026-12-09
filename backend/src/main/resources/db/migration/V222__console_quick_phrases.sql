-- Consola · Textos prearmados del comentario de revisión.
-- Cada monitorista guarda sus textos por tipo de decisión y los ve solo él. Máximo 5 por tipo (regla en el backend).
CREATE TABLE console_quick_phrase (
    id                  uuid PRIMARY KEY,
    instance_country_id uuid         NOT NULL,
    username            varchar(160) NOT NULL,
    kind                varchar(24)  NOT NULL,
    body                varchar(300) NOT NULL,
    position            integer      NOT NULL DEFAULT 0,
    created_at          timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT ck_console_quick_phrase_kind CHECK (kind IN ('CONFIRM', 'DISMISS', 'PATROL_CONFIRM', 'PATROL_DISMISS', 'PANIC'))
);

CREATE INDEX ix_console_quick_phrase_owner ON console_quick_phrase (instance_country_id, username, kind, position);
CREATE UNIQUE INDEX ux_console_quick_phrase_body ON console_quick_phrase (instance_country_id, username, kind, lower(body));

-- Textos iniciales por caso de la Consola, uno por cada usuario de SGI (app_user) de la instancia.
--   CONFIRM         Aprobar una excepción VISINT (no cumple): acción correctiva.
--   DISMISS         Descartar una excepción VISINT (sí cumple): motivo.
--   PATROL_CONFIRM  Aprobar hitos de una ronda de patrulla que no cumplen.
--   PATROL_DISMISS  Descartar la ronda de patrulla: todos los hitos cumplen.
--   PANIC           Atender una alarma (Botón de Pánico o Código de coacción).
-- El monitorista puede quitarlos o reemplazarlos; el máximo de 5 por tipo lo aplica el backend.
INSERT INTO console_quick_phrase(id, instance_country_id, username, kind, body, position, created_at)
SELECT gen_random_uuid(), u.instance_country_id, u.username, t.kind, t.body, t.position, now()
  FROM app_user u
  CROSS JOIN (VALUES
    ('CONFIRM', 0, 'Se solicitó al agente repetir la captura con la iluminación y el encuadre indicados en el estándar y confirmar el resultado con el supervisor del puesto.'),
    ('CONFIRM', 1, 'Se instruyó al agente sobre el uso correcto del uniforme y los elementos de protección personal; se verificará en la siguiente ronda.'),
    ('CONFIRM', 2, 'Se coordinó con el supervisor del punto la revisión del estándar y la actualización de la foto de referencia.'),
    ('CONFIRM', 3, 'Se notificó al agente la novedad y se programó una supervisión presencial del puesto en las próximas 24 horas.'),
    ('CONFIRM', 4, 'Se solicitó al agente registrar la novedad en la bitácora y adjuntar la evidencia faltante antes de cerrar el turno.'),
    ('DISMISS', 0, 'La ejecución sí cumple: la diferencia se debe a la iluminación del puesto y no a una falta del agente.'),
    ('DISMISS', 1, 'La ejecución sí cumple: la foto de referencia está desactualizada y se solicitó su actualización.'),
    ('DISMISS', 2, 'La ejecución sí cumple: el agente llevó a cabo la actividad y el ángulo de la toma no coincide con el estándar.'),
    ('DISMISS', 3, 'La ejecución sí cumple: el personal y el puesto corresponden; se verificó con el supervisor del punto.'),
    ('DISMISS', 4, 'La ejecución sí cumple: la novedad fue registrada correctamente y la alerta se descarta por falso positivo de VISINT.'),
    ('PATROL_CONFIRM', 0, 'Hitos no cumplen: se solicitó al agente repetir la ronda completa con la iluminación adecuada y confirmar con el supervisor del puesto.'),
    ('PATROL_CONFIRM', 1, 'Hitos no cumplen: se instruyó al agente sobre el recorrido y el registro de cada hito; se verificará en la próxima ronda.'),
    ('PATROL_CONFIRM', 2, 'Hitos no cumplen: se coordinó con el supervisor del punto la revisión de los hitos y de las fotos de referencia.'),
    ('PATROL_CONFIRM', 3, 'Hitos no cumplen: se notificó la novedad y se programó una supervisión presencial de la ronda.'),
    ('PATROL_CONFIRM', 4, 'Hitos no cumplen: se solicitó al agente registrar la novedad en la bitácora y adjuntar la evidencia faltante.'),
    ('PATROL_DISMISS', 0, 'La ronda cumple: los hitos fueron registrados y la diferencia se debe a la iluminación del puesto.'),
    ('PATROL_DISMISS', 1, 'La ronda cumple: las fotos de referencia de los hitos están desactualizadas y se solicitó su actualización.'),
    ('PATROL_DISMISS', 2, 'La ronda cumple: el agente recorrió los hitos y el ángulo de la toma no coincide con el estándar.'),
    ('PATROL_DISMISS', 3, 'La ronda cumple: se verificó con el supervisor del punto que el recorrido se realizó completo.'),
    ('PATROL_DISMISS', 4, 'La ronda cumple: la alerta se descarta por falso positivo de VISINT en los hitos señalados.'),
    ('PANIC', 0, 'Se contactó al agente por radio; confirmó que se encuentra en buen estado y que la activación fue accidental.'),
    ('PANIC', 1, 'Se verificó la cámara del puesto y no se observó ninguna situación de riesgo. Se informó al supervisor del punto.'),
    ('PANIC', 2, 'Se comunicó con el supervisor del punto, quien confirmó la situación del agente y del puesto.'),
    ('PANIC', 3, 'Alarma de coacción: se verificó discretamente con el agente mediante la consigna de seguridad y respondió correctamente.'),
    ('PANIC', 4, 'Se activó el protocolo de respuesta y se coordinó con el supervisor del punto la verificación presencial.')
  ) AS t(kind, position, body)
 WHERE u.active
ON CONFLICT DO NOTHING;
