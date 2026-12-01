-- Consola · Incumplimientos: un relevo sin registrar aparece 10 minutos ANTES de la hora de inicio del turno como
-- «A discreción de Monitoreo» y, desde la hora de inicio, como «Relevo tardío». La tolerancia posterior al inicio
-- (console.non_compliance.relief_grace_minutes) ya no aplica a Incumplimientos y se conserva para los relevos vencidos de Consignas.
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'console.non_compliance.relief_monitor_window_minutes', '10', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
