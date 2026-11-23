-- Simulador de sanciones para pruebas (POST /api/internal/sanctions/simulator, sin token).
-- Bandera booleana por instancia en operational_setting: 'false' (apagado) por defecto.
-- Con 'false', el simulador responde 404 y no crea nada. Encenderlo solo en ambientes de prueba:
--   UPDATE operational_setting SET setting_value='true', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='sanction.simulator.enabled';
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'sanction.simulator.enabled', 'false', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
