-- Envío de sanciones a DHO con registroComando v2 (registro único): bandera booleana por instancia en
-- operational_setting, 'false' (apagado) por defecto. Reemplaza la variable de entorno SGI_DHO_SANCTION_V2_ENABLED.
-- Apagada: las sanciones de supervisión quedan en cola y las de incidentes usan el envío anterior.
-- Se lee en cada ciclo del envío (cada 30 s): encenderla no requiere reiniciar.
--   UPDATE operational_setting SET setting_value='true', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='sanction.dho_v2.enabled';
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'sanction.dho_v2.enabled', 'false', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
