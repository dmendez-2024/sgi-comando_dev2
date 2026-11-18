-- Consultas de Lista Blanca/Negra por cliente y punto, ordenadas por actualización.
CREATE INDEX ix_access_control_entry_page
    ON access_control_entry (instance_country_id, client_id, list_type, updated_at DESC, id DESC);

CREATE INDEX ix_access_control_entry_point_filter
    ON access_control_entry_point (instance_country_id, point_id, entry_id, revoked_at);

CREATE INDEX ix_access_control_entry_accreditation
    ON access_control_entry (instance_country_id, client_id, list_type, lower(accreditation));

CREATE INDEX ix_access_control_entry_created
    ON access_control_entry (instance_country_id, client_id, list_type, created_at);
