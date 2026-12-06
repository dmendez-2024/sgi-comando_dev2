-- Sanción automática por consigna no cumplida, según cómo esté configurada la consigna. Ambos casos quedan activados:
--   «Todo el tiempo» (vale hasta terminar el turno): se sanciona al cerrar el turno sincronizado del agente.
--   Rango específico (calendario con hora desde / hasta): se sanciona apenas termina su rango sin registrarla.
-- Claves (operational_setting; se leen en cada ciclo, un cambio en la base rige sin reiniciar):
--   sanction.system.enabled                     'true'   interruptor general de las sanciones automáticas del sistema
--   sanction.system.patrol_enabled              'true'   patrulla sin nada hecho: sanción leve al terminar su ventana
--                                                        (la incompleta va a Consola para que el monitor genere la sanción)
--   sanction.system.consignment_shift_enabled   'true'   consigna «todo el tiempo»
--   sanction.system.consignment_range_enabled   'true'   consigna con rango específico
--   sanction.system.consignment_severity        'LOW'    gravedad de la consigna «todo el tiempo»  (LOW | MEDIUM | HIGH)
--   sanction.system.consignment_range_severity 'LOW'    gravedad de la consigna con rango específico (leve)
INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, s.setting_key, s.setting_value, 'flyway', now()
FROM instance_country_context c
CROSS JOIN (VALUES ('sanction.system.patrol_enabled', 'true'),
                   ('sanction.system.consignment_shift_enabled', 'true'),
                   ('sanction.system.consignment_range_enabled', 'true'),
                   ('sanction.system.consignment_range_severity', 'LOW')) AS s(setting_key, setting_value)
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;

-- Los interruptores venían apagados desde V172: se encienden.
UPDATE operational_setting
   SET setting_value = 'true', updated_by_username = 'flyway', updated_at = now()
 WHERE setting_key IN ('sanction.system.enabled', 'sanction.system.patrol_enabled');
