-- Solo para lectura de credenciales heredadas que contienen MD5(identificación).
-- El QR nuevo conserva su token aleatorio y SHA-256.
CREATE INDEX IF NOT EXISTS idx_access_control_person_legacy_md5
    ON access_control_person(instance_country_id, md5(identification))
    WHERE object_type = 'PAX';
