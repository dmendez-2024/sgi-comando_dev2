-- Reintento de envíos de sanciones a DHO que quedaron FAILED (GET/POST /api/internal/sanctions/delivery-retry, sin token).
-- Bandera booleana por instancia en operational_setting: 'false' (apagado) por defecto.
-- Con 'false', el endpoint responde 404 y no toca nada. Encenderlo solo mientras se recuperan envíos:
--   UPDATE operational_setting SET setting_value='true' WHERE setting_key='sanction.delivery_retry.enabled';
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'sanction.delivery_retry.enabled', 'false', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
