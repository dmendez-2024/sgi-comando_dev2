-- Umbrales por defecto de VISINT en 0.50 (operational_setting, por base):
--   visint.match_threshold              fotos del lugar (patrullas, consignas, bitácora, puesto del relevo) cuando la tarea no tiene umbral propio.
--   visint.relief_face.match_threshold  rostro del agente entrante en el relevo.
-- Los umbrales propios de cada tarea (hito de patrulla, evidencia de consigna, campo de bitácora, puesto) no se tocan.
-- Se cambian solo los que siguen como los dejó la migración (updated_by_username 'flyway'); un valor puesto a mano se respeta.
-- Para cambiarlos después en un ambiente:
--   UPDATE operational_setting SET setting_value='<valor>', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='<clave>';
UPDATE operational_setting
   SET setting_value = '0.50', updated_at = now()
 WHERE setting_key IN ('visint.match_threshold', 'visint.relief_face.match_threshold')
   AND updated_by_username = 'flyway';

INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, s.setting_key, s.setting_value, 'flyway', now()
FROM instance_country_context c
CROSS JOIN (VALUES ('visint.match_threshold', '0.50'),
                   ('visint.relief_face.match_threshold', '0.50')) AS s(setting_key, setting_value)
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
