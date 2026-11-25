-- COM: varios Asistentes de Operaciones pueden compartir una Compañía.
-- IDENT resuelve cada alcance por persona_id; el alias compartido "asistente"
-- se conserva para reconocer que las filas fueron administradas por COM.
DROP INDEX IF EXISTS ux_user_operational_scope_company_responsible;

UPDATE user_operational_scope
SET username = 'asistente', updated_at = now()
WHERE scope_type = 'COMPANY'
  AND username = 'asistente2';

CREATE UNIQUE INDEX IF NOT EXISTS ux_user_operational_scope_company_responsible
  ON user_operational_scope(instance_country_id, username, scope_type, scope_id)
  WHERE scope_type = 'COMPANY'
    AND username = 'coord'
    AND scope_id IS NOT NULL;
