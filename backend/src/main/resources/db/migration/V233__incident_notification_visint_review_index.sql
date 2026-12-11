-- Consola · VISINT e Incidentes: estado, código del incidente y enlaces buscan por visintReviewId con el mismo LIKE + cast
-- (VisintExceptionResource, IncidentNotificationResource). Índice parcial con el mismo predicado y la misma expresión.
CREATE INDEX IF NOT EXISTS ix_incident_notification_visint_review
 ON incident_notification (instance_country_id, ((cast(payload_json as jsonb)->>'visintReviewId')), updated_at DESC)
 WHERE payload_json LIKE '%"visintReviewId"%';
