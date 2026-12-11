-- La publicación automática de Reportería OBSINT queda encendida por defecto.
-- Idempotente: solo cambia la fila que sigue en el valor sembrado (false, flyway).
-- Un apagado hecho después, con otro usuario, no se vuelve a encender.
UPDATE operational_setting
   SET setting_value = 'true', updated_at = now()
 WHERE setting_key = 'obsint.reporting.enabled'
   AND setting_value = 'false'
   AND updated_by_username = 'flyway';
