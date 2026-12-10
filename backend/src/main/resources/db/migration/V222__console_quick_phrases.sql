-- Consola · Textos prearmados del comentario de revisión.
-- Cada monitorista guarda sus textos por tipo de decisión y los ve solo él. Máximo 5 por tipo (regla en el backend).
-- Idempotente: si la tabla, el índice o el texto ya existen, repetir la migración no falla.
-- Cada tipo habla solo de su caso:
--   CONFIRM         VISINT no cumple: acción correctiva.
--   DISMISS         VISINT sí cumple: motivo para descartar la alerta.
--   PATROL_CONFIRM  Ronda con hitos que no cumplen: acción correctiva.
--   PATROL_DISMISS  Ronda en la que todos los hitos sí cumplen: motivo del descarte.
--   PANIC           Botón de pánico.
--   DURESS          Código de coacción. No se mezcla con el botón de pánico.
CREATE TABLE IF NOT EXISTS console_quick_phrase (
    id                  uuid PRIMARY KEY,
    instance_country_id uuid         NOT NULL,
    username            varchar(160) NOT NULL,
    kind                varchar(24)  NOT NULL,
    body                varchar(300) NOT NULL,
    position            integer      NOT NULL DEFAULT 0,
    created_at          timestamp with time zone NOT NULL DEFAULT now()
);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_console_quick_phrase_kind') THEN
        ALTER TABLE console_quick_phrase DROP CONSTRAINT ck_console_quick_phrase_kind;
    END IF;
    ALTER TABLE console_quick_phrase
        ADD CONSTRAINT ck_console_quick_phrase_kind
        CHECK (kind IN ('CONFIRM', 'DISMISS', 'PATROL_CONFIRM', 'PATROL_DISMISS', 'PANIC', 'DURESS'));
END $$;

CREATE INDEX IF NOT EXISTS ix_console_quick_phrase_owner ON console_quick_phrase (instance_country_id, username, kind, position);
CREATE UNIQUE INDEX IF NOT EXISTS ux_console_quick_phrase_body ON console_quick_phrase (instance_country_id, username, kind, lower(body));

-- Corrige textos ya sembrados que no correspondían al caso, sin tocar uno que el monitorista haya editado.
UPDATE console_quick_phrase SET body = 'Se indicó al agente repetir la captura con la iluminación y el encuadre del estándar, y confirmar el resultado con el supervisor del puesto.'
 WHERE kind = 'CONFIRM' AND body = 'Se solicitó al agente repetir la captura con la iluminación y el encuadre indicados en el estándar y confirmar el resultado con el supervisor del puesto.';
UPDATE console_quick_phrase SET body = 'Se instruyó al agente sobre el uniforme y los elementos que debe mostrar la foto; se verificará en la siguiente ejecución.'
 WHERE kind = 'CONFIRM' AND body = 'Se instruyó al agente sobre el uso correcto del uniforme y los elementos de protección personal; se verificará en la siguiente ronda.';
UPDATE console_quick_phrase SET body = 'Se notificó al agente que la ejecución no cumple el umbral de VISINT y se programó una supervisión presencial del puesto.'
 WHERE kind = 'CONFIRM' AND body = 'Se coordinó con el supervisor del punto la revisión del estándar y la actualización de la foto de referencia.';
UPDATE console_quick_phrase SET body = 'Se solicitó al agente registrar la novedad en la bitácora y adjuntar la evidencia que sí corresponde antes de cerrar el turno.'
 WHERE kind = 'CONFIRM' AND body = 'Se notificó al agente la novedad y se programó una supervisión presencial del puesto en las próximas 24 horas.';
UPDATE console_quick_phrase SET body = 'Se coordinó con el supervisor del punto la corrección del procedimiento de captura y el refuerzo al agente.'
 WHERE kind = 'CONFIRM' AND body = 'Se solicitó al agente registrar la novedad en la bitácora y adjuntar la evidencia faltante antes de cerrar el turno.';

UPDATE console_quick_phrase SET body = 'Hitos que no cumplen: se solicitó al agente repetir esos hitos con la iluminación adecuada y confirmar con el supervisor del puesto.'
 WHERE kind = 'PATROL_CONFIRM' AND body = 'Hitos no cumplen: se solicitó al agente repetir la ronda completa con la iluminación adecuada y confirmar con el supervisor del puesto.';
UPDATE console_quick_phrase SET body = 'Hitos que no cumplen: se instruyó al agente sobre el recorrido y el registro de cada hito; se verificará en la próxima ronda.'
 WHERE kind = 'PATROL_CONFIRM' AND body = 'Hitos no cumplen: se instruyó al agente sobre el recorrido y el registro de cada hito; se verificará en la próxima ronda.';
UPDATE console_quick_phrase SET body = 'Hitos que no cumplen: se notificó la novedad y se programó una supervisión presencial de la ronda.'
 WHERE kind = 'PATROL_CONFIRM' AND body = 'Hitos no cumplen: se coordinó con el supervisor del punto la revisión de los hitos y de las fotos de referencia.';
UPDATE console_quick_phrase SET body = 'Hitos que no cumplen: se solicitó al agente registrar la novedad en la bitácora y repetir la evidencia de los hitos observados.'
 WHERE kind = 'PATROL_CONFIRM' AND body = 'Hitos no cumplen: se notificó la novedad y se programó una supervisión presencial de la ronda.';
UPDATE console_quick_phrase SET body = 'Hitos que no cumplen: se coordinó con el supervisor del punto la corrección del recorrido y el refuerzo al agente.'
 WHERE kind = 'PATROL_CONFIRM' AND body = 'Hitos no cumplen: se solicitó al agente registrar la novedad en la bitácora y adjuntar la evidencia faltante.';

UPDATE console_quick_phrase SET body = 'La ejecución sí cumple: el agente realizó la actividad y el ángulo de la toma no coincide con el estándar.'
 WHERE kind = 'DISMISS' AND body = 'La ejecución sí cumple: el agente llevó a cabo la actividad y el ángulo de la toma no coincide con el estándar.';
UPDATE console_quick_phrase SET body = 'La ejecución sí cumple: la alerta se descarta por falso positivo de VISINT.'
 WHERE kind = 'DISMISS' AND body = 'La ejecución sí cumple: la novedad fue registrada correctamente y la alerta se descarta por falso positivo de VISINT.';

UPDATE console_quick_phrase SET body = 'La ronda sí cumple: los hitos fueron registrados y la diferencia se debe a la iluminación del puesto.'
 WHERE kind = 'PATROL_DISMISS' AND body = 'La ronda cumple: los hitos fueron registrados y la diferencia se debe a la iluminación del puesto.';
UPDATE console_quick_phrase SET body = 'La ronda sí cumple: las fotos de referencia de los hitos están desactualizadas y se solicitó su actualización.'
 WHERE kind = 'PATROL_DISMISS' AND body = 'La ronda cumple: las fotos de referencia de los hitos están desactualizadas y se solicitó su actualización.';
UPDATE console_quick_phrase SET body = 'La ronda sí cumple: el agente recorrió los hitos y el ángulo de la toma no coincide con el estándar.'
 WHERE kind = 'PATROL_DISMISS' AND body = 'La ronda cumple: el agente recorrió los hitos y el ángulo de la toma no coincide con el estándar.';
UPDATE console_quick_phrase SET body = 'La ronda sí cumple: se verificó con el supervisor del punto que el recorrido se realizó completo.'
 WHERE kind = 'PATROL_DISMISS' AND body = 'La ronda cumple: se verificó con el supervisor del punto que el recorrido se realizó completo.';
UPDATE console_quick_phrase SET body = 'La ronda sí cumple: la alerta se descarta por falso positivo de VISINT en los hitos señalados.'
 WHERE kind = 'PATROL_DISMISS' AND body = 'La ronda cumple: la alerta se descarta por falso positivo de VISINT en los hitos señalados.';

UPDATE console_quick_phrase SET body = 'Se comunicó con el supervisor del punto, quien confirmó que el agente y el puesto están en orden.'
 WHERE kind = 'PANIC' AND body = 'Se comunicó con el supervisor del punto, quien confirmó la situación del agente y del puesto.';
UPDATE console_quick_phrase SET body = 'Se contactó al agente; confirmó que se encuentra bien y que la activación del botón de pánico fue accidental.'
 WHERE kind = 'PANIC' AND body = 'Se contactó al agente por radio; confirmó que se encuentra en buen estado y que la activación fue accidental.';
UPDATE console_quick_phrase SET body = 'Se contactó al agente por radio y confirmó una novedad real en el puesto; se coordinó la respuesta con el supervisor.'
 WHERE kind = 'PANIC' AND body = 'Alarma de coacción: se verificó discretamente con el agente mediante la consigna de seguridad y respondió correctamente.';
UPDATE console_quick_phrase SET body = 'Se activó el protocolo de respuesta del botón de pánico y se coordinó la verificación presencial con el supervisor del punto.'
 WHERE kind = 'PANIC' AND body = 'Se activó el protocolo de respuesta y se coordinó con el supervisor del punto la verificación presencial.';

-- Textos iniciales, uno por cada usuario activo. No duplica el mismo texto del mismo caso.
INSERT INTO console_quick_phrase(id, instance_country_id, username, kind, body, position, created_at)
SELECT gen_random_uuid(), u.instance_country_id, u.username, t.kind, t.body, t.position, now()
  FROM app_user u
  CROSS JOIN (VALUES
    ('CONFIRM', 0, 'Se indicó al agente repetir la captura con la iluminación y el encuadre del estándar, y confirmar el resultado con el supervisor del puesto.'),
    ('CONFIRM', 1, 'Se instruyó al agente sobre el uniforme y los elementos que debe mostrar la foto; se verificará en la siguiente ejecución.'),
    ('CONFIRM', 2, 'Se notificó al agente que la ejecución no cumple el umbral de VISINT y se programó una supervisión presencial del puesto.'),
    ('CONFIRM', 3, 'Se solicitó al agente registrar la novedad en la bitácora y adjuntar la evidencia que sí corresponde antes de cerrar el turno.'),
    ('CONFIRM', 4, 'Se coordinó con el supervisor del punto la corrección del procedimiento de captura y el refuerzo al agente.'),
    ('DISMISS', 0, 'La ejecución sí cumple: la diferencia se debe a la iluminación del puesto y no a una falta del agente.'),
    ('DISMISS', 1, 'La ejecución sí cumple: la foto de referencia está desactualizada y se solicitó su actualización.'),
    ('DISMISS', 2, 'La ejecución sí cumple: el agente realizó la actividad y el ángulo de la toma no coincide con el estándar.'),
    ('DISMISS', 3, 'La ejecución sí cumple: el personal y el puesto corresponden; se verificó con el supervisor del punto.'),
    ('DISMISS', 4, 'La ejecución sí cumple: la alerta se descarta por falso positivo de VISINT.'),
    ('PATROL_CONFIRM', 0, 'Hitos que no cumplen: se solicitó al agente repetir esos hitos con la iluminación adecuada y confirmar con el supervisor del puesto.'),
    ('PATROL_CONFIRM', 1, 'Hitos que no cumplen: se instruyó al agente sobre el recorrido y el registro de cada hito; se verificará en la próxima ronda.'),
    ('PATROL_CONFIRM', 2, 'Hitos que no cumplen: se notificó la novedad y se programó una supervisión presencial de la ronda.'),
    ('PATROL_CONFIRM', 3, 'Hitos que no cumplen: se solicitó al agente registrar la novedad en la bitácora y repetir la evidencia de los hitos observados.'),
    ('PATROL_CONFIRM', 4, 'Hitos que no cumplen: se coordinó con el supervisor del punto la corrección del recorrido y el refuerzo al agente.'),
    ('PATROL_DISMISS', 0, 'La ronda sí cumple: los hitos fueron registrados y la diferencia se debe a la iluminación del puesto.'),
    ('PATROL_DISMISS', 1, 'La ronda sí cumple: las fotos de referencia de los hitos están desactualizadas y se solicitó su actualización.'),
    ('PATROL_DISMISS', 2, 'La ronda sí cumple: el agente recorrió los hitos y el ángulo de la toma no coincide con el estándar.'),
    ('PATROL_DISMISS', 3, 'La ronda sí cumple: se verificó con el supervisor del punto que el recorrido se realizó completo.'),
    ('PATROL_DISMISS', 4, 'La ronda sí cumple: la alerta se descarta por falso positivo de VISINT en los hitos señalados.'),
    ('PANIC', 0, 'Se contactó al agente; confirmó que se encuentra bien y que la activación del botón de pánico fue accidental.'),
    ('PANIC', 1, 'Se verificó la cámara del puesto y no se observó ninguna situación de riesgo. Se informó al supervisor del punto.'),
    ('PANIC', 2, 'Se comunicó con el supervisor del punto, quien confirmó que el agente y el puesto están en orden.'),
    ('PANIC', 3, 'Se contactó al agente por radio y confirmó una novedad real en el puesto; se coordinó la respuesta con el supervisor.'),
    ('PANIC', 4, 'Se activó el protocolo de respuesta del botón de pánico y se coordinó la verificación presencial con el supervisor del punto.'),
    ('DURESS', 0, 'Código de coacción: no hubo respuesta al desafío dentro del tiempo. Se verificó de forma discreta y se coordinó con el supervisor del punto.'),
    ('DURESS', 1, 'Código de coacción: la respuesta al desafío fue incorrecta. Se mantuvo la verificación discreta y se informó al supervisor del punto.'),
    ('DURESS', 2, 'Código de coacción: se verificó de forma discreta con el agente mediante la consigna y respondió correctamente; no hay situación de riesgo.'),
    ('DURESS', 3, 'Código de coacción: se observó la cámara del puesto sin delatar la verificación y no se advirtió una situación de riesgo.'),
    ('DURESS', 4, 'Código de coacción: se activó el protocolo de respuesta y se coordinó la verificación presencial con el supervisor del punto.')
  ) AS t(kind, position, body)
 WHERE u.active
ON CONFLICT (instance_country_id, username, kind, lower(body)) DO NOTHING;
