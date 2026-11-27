-- Consola · Incumplimientos: el relevo no registrado aparece apenas pasa 1 minuto desde la hora de inicio del turno (antes 120).
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'console.non_compliance.relief_grace_minutes', '1', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key)
DO UPDATE SET setting_value='1', updated_by_username='flyway', updated_at=now();
