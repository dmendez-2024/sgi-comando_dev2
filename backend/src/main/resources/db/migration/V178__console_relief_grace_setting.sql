-- Consola · Incumplimientos: minutos de tolerancia desde el inicio del turno antes de mostrar un relevo como no realizado.
-- Por instancia en operational_setting, '120' por defecto. Se lee en cada consulta: cambiarlo no requiere reiniciar.
--   UPDATE operational_setting SET setting_value='90', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='console.non_compliance.relief_grace_minutes';
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'console.non_compliance.relief_grace_minutes', '120', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
