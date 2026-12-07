-- Idempotente: se puede re-ejecutar; si la fila ya existe (o se cambió a mano) se conserva su valor.
-- Margen para cambiar asignaciones antes del inicio del turno (operational_setting, por base):
--   assignments.edit_margin_minutes  minutos antes del inicio del turno hasta los que Asignaciones (Borrador o publicado)
--                                    permite asignar, reemplazar o retirar. Antes regía un corte fijo "desde mañana 00:00".
-- Para cambiarlo en un ambiente:
--   UPDATE operational_setting SET setting_value='<minutos>', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='assignments.edit_margin_minutes';
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, 'assignments.edit_margin_minutes', '60', 'flyway', now()
FROM instance_country_context c
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
