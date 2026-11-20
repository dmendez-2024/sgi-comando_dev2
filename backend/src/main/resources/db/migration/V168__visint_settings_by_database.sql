-- Ajustes de VISINT y del radio GPS por base (operational_setting), sin variables de entorno:
--   visint.match_threshold              '0.70'  umbral por defecto de las fotos del lugar (patrullas, consignas, bitácora, puesto
--                                                del relevo) cuando la tarea no tiene umbral propio. Antes: SGI_VISINT_MATCH_THRESHOLD.
--   visint.relief_face.enabled          'true'  rostro del agente entrante en el relevo, encendido por defecto.
--   visint.relief_face.match_threshold  '0.70'  umbral del rostro.
--   evidence.default_radius_m           '50'    radio GPS (m) por defecto del aviso "Fuera del radio GPS". Antes: sgi.evidence.default-radius-m.
-- V166 creó los del rostro en 'false' / '0.60': se cambian solo si siguen tal como los dejó la migración
-- (updated_by_username 'flyway'); un valor puesto a mano se respeta. Los que no existan se crean.
-- Para cambiarlos en un ambiente:
--   UPDATE operational_setting SET setting_value='<valor>', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='<clave>';
UPDATE operational_setting
   SET setting_value = 'true', updated_at = now()
 WHERE setting_key = 'visint.relief_face.enabled' AND setting_value = 'false' AND updated_by_username = 'flyway';

UPDATE operational_setting
   SET setting_value = '0.70', updated_at = now()
 WHERE setting_key = 'visint.relief_face.match_threshold' AND setting_value = '0.60' AND updated_by_username = 'flyway';

INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, s.setting_key, s.setting_value, 'flyway', now()
FROM instance_country_context c
CROSS JOIN (VALUES ('visint.match_threshold', '0.70'),
                   ('visint.relief_face.enabled', 'true'),
                   ('visint.relief_face.match_threshold', '0.70'),
                   ('evidence.default_radius_m', '50')) AS s(setting_key, setting_value)
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
