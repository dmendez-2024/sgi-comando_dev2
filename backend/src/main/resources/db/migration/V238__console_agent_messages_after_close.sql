-- Mensajes al agente (Consola › caso › Mensaje al agente) que pedían rehacer algo que el sistema ya cerró:
--   * el relevo se recibe una sola vez por asignación (no se repiten sus fotos ni se completa el inventario);
--   * el caso de VISINT de una patrulla llega con la ronda ya cerrada ("Esta patrulla ya está cerrada");
--   * un registro de bitácora no se edita (solo se crea y se marca la salida);
--   * el cumplimiento de una consigna se confirma una sola vez.
-- Ahora son correctivos para la próxima vez o piden responder por el chat.
-- Solo cambia el texto inicial de catálogo ('sgi-catalogo') que nadie editó: si un administrador ya lo cambió
-- en Administrar, el texto anterior no coincide y se respeta.
UPDATE console_quick_phrase q
   SET body = t.new_body
  FROM (VALUES
    ('AGENT_RELIEF',
     'Centro de Monitoreo: las fotos de su relevo no cumplen el estándar. Repita la captura con buena luz y el encuadre indicado.',
     'Centro de Monitoreo: las fotos de su relevo no cumplen el estándar. En su próximo relevo tómelas con buena luz y el encuadre indicado.'),
    ('AGENT_RELIEF',
     'Centro de Monitoreo: falta el inventario del puesto en su relevo. Complételo en la app y reporte cualquier faltante.',
     'Centro de Monitoreo: su relevo se envió sin el inventario completo del puesto. Reporte ahora los faltantes por este chat y complete el inventario en su próximo relevo.'),
    ('AGENT_PATROL',
     'Centro de Monitoreo: su patrulla quedó incompleta. Complete los hitos pendientes y registre la evidencia de cada uno.',
     'Centro de Monitoreo: su patrulla quedó incompleta. Informe por este chat el motivo y registre todos los hitos en la próxima ronda.'),
    ('AGENT_PATROL',
     'Centro de Monitoreo: las fotos de algunos hitos no cumplen el estándar. Repítalas con buena iluminación y el encuadre indicado.',
     'Centro de Monitoreo: las fotos de algunos hitos no cumplen el estándar. En la próxima ronda tómelas con buena iluminación y el encuadre indicado.'),
    ('AGENT_ACCESS',
     'Centro de Monitoreo: el documento registrado no es legible o no corresponde. Vuelva a capturarlo completo y con buena luz.',
     'Centro de Monitoreo: el documento registrado no es legible o no corresponde. En los próximos registros captúrelo completo y con buena luz.'),
    ('AGENT_ADHOC',
     'Centro de Monitoreo: la consigna quedó cumplida parcialmente. Complete lo pendiente y registre la evidencia.',
     'Centro de Monitoreo: la consigna quedó cumplida parcialmente. Informe por este chat lo que quedó pendiente y el motivo.'),
    ('AGENT_ADHOC',
     'Centro de Monitoreo: la evidencia de la consigna no cumple el estándar. Repita la captura con el encuadre indicado.',
     'Centro de Monitoreo: la evidencia de la consigna no cumple el estándar. Si la app se lo permite, repita la captura; si no, cuide el encuadre la próxima vez.')
  ) AS t(kind, old_body, new_body)
 WHERE q.username = 'sgi-catalogo'
   AND q.kind = t.kind
   AND q.body = t.old_body
   AND NOT EXISTS (SELECT 1 FROM console_quick_phrase d
                    WHERE d.instance_country_id = q.instance_country_id AND d.username = q.username
                      AND d.kind = q.kind AND lower(d.body) = lower(t.new_body));
