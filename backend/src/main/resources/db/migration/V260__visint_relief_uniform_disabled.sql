-- VISINT Porte queda apagada por ahora (deshace el encendido de V258): VISINT no revisa el uniforme del agente entrante.
-- Para encenderla en un ambiente:
--   UPDATE operational_setting SET setting_value='true', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='visint.relief_uniform.enabled';
UPDATE operational_setting SET setting_value='false', updated_by_username='flyway', updated_at=now()
 WHERE setting_key='visint.relief_uniform.enabled';
