-- Idempotente: se puede re-ejecutar; si la fila ya existe (o se cambió a mano) se conserva su valor.
-- Tolerancia de Consola para coberturas tardías (operational_setting, por base):
--   console.non_compliance.late_coverage_grace_minutes  minutos desde que el agente quedó asignado (asignación o primera
--                                                       publicación del plan, lo último) durante los que Consola no muestra
--                                                       «Relevo tardío» si eso ocurrió después del inicio del turno.
-- Para cambiarlo en un ambiente:
--   UPDATE operational_setting SET setting_value='<minutos>', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='console.non_compliance.late_coverage_grace_minutes';
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'console.non_compliance.late_coverage_grace_minutes', '60', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
