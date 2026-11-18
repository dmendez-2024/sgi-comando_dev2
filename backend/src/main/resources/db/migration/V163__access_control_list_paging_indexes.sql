-- Consultas de Lista Blanca/Negra por cliente y punto, ordenadas por actualización.
CREATE INDEX IF NOT EXISTS ix_access_control_entry_page
    ON access_control_entry (instance_country_id, client_id, list_type, updated_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS ix_access_control_entry_point_filter
    ON access_control_entry_point (instance_country_id, point_id, entry_id, revoked_at);

CREATE INDEX IF NOT EXISTS ix_access_control_entry_accreditation
    ON access_control_entry (instance_country_id, client_id, list_type, lower(accreditation));

CREATE INDEX IF NOT EXISTS ix_access_control_entry_created
    ON access_control_entry (instance_country_id, client_id, list_type, created_at);

-- Si otro ambiente ya ejecutó los índices bajo V162, Flyway puede reparar
-- esa versión sin ejecutar la actualización de comunicación. Reconciliamos
-- también ese dato sin alterar los registros que ya tienen el nombre nuevo.
UPDATE communication_room
   SET name = 'Cajamarca P.S.', updated_at = now()
 WHERE code = 'COMANDO_DIFUSION' AND source = 'COMANDO_BROADCAST'
   AND name IS DISTINCT FROM 'Cajamarca P.S.';
