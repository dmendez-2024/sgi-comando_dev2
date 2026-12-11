-- Consola · Incumplimientos: estado, código del incidente y "atención requerida" se calculaban releyendo el JSON de todas las
-- notificaciones por cada fila. NonComplianceResource.LINKS agrupa una vez por consulta solo las que llevan nonComplianceId;
-- este índice parcial (mismo LIKE y misma expresión) deja a esa agrupación leer únicamente esas filas.
CREATE INDEX IF NOT EXISTS ix_incident_notification_non_compliance
 ON incident_notification (instance_country_id, ((cast(payload_json as jsonb)->>'nonComplianceId')), updated_at DESC)
 WHERE payload_json LIKE '%"nonComplianceId"%';
