-- VISINT Porte (V256) queda encendida por defecto, como el rostro del relevo (V168):
--   visint.relief_uniform.enabled  'true'  uniforme y presentación del agente entrante (fotos de frente y de perfil).
-- Si ya hay un valor puesto a mano se respeta.
-- Para apagarla en un ambiente:
--   UPDATE operational_setting SET setting_value='false', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='visint.relief_uniform.enabled';
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'visint.relief_uniform.enabled', 'true', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
