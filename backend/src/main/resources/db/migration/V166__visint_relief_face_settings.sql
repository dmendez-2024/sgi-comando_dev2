-- Validación del rostro del agente entrante en el relevo (VISINT FACE, V164): ajustes de la instancia en operational_setting.
--   visint.relief_face.enabled          'true' / 'false'
--   visint.relief_face.match_threshold  '0.00'–'1.00'
-- Se crean apagados para que el despliegue no active la validación en ningún ambiente; se enciende por base:
--   UPDATE operational_setting SET setting_value='true', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='visint.relief_face.enabled';
-- Si el ajuste ya existe (creado a mano), se conserva su valor: ON CONFLICT DO NOTHING.
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, s.setting_key, s.setting_value, 'flyway', now()
FROM instance_country_context c
CROSS JOIN (VALUES ('visint.relief_face.enabled', 'false'),
                   ('visint.relief_face.match_threshold', '0.60')) AS s(setting_key, setting_value)
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
