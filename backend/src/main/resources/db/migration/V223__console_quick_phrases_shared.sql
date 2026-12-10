-- Consola · Los textos prearmados son un catálogo del país, no de cada usuario.
-- Quien puede abrir la revisión (Consola) ve y usa las mismas opciones. V222 los copió solo a los
-- usuarios activos de ese momento; esta migración deja una sola copia, con el usuario reservado
-- 'sgi-catalogo', para cada país. No pisa un texto que ya esté en el catálogo.
INSERT INTO console_quick_phrase(id, instance_country_id, username, kind, body, position, created_at)
SELECT gen_random_uuid(), c.instance_country_id, 'sgi-catalogo', t.kind, t.body, t.position, now()
  FROM instance_country_context c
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
ON CONFLICT (instance_country_id, username, kind, lower(body)) DO NOTHING;
