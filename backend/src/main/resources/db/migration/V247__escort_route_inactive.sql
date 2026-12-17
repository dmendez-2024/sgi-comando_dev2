-- Mi Ruta: eliminar una ruta desde SGI Operador (CORE 0062) es una baja lógica. La ruta pasa a INACTIVE con la fecha
-- de baja y deja de listarse en el dispositivo; sus puntos y el historial de recorridos se conservan.

DO $$
DECLARE c record;
BEGIN
    FOR c IN SELECT conname FROM pg_constraint
              WHERE conrelid = 'escort_route'::regclass AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%status%' LOOP
        EXECUTE format('ALTER TABLE escort_route DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;

ALTER TABLE escort_route
    ADD COLUMN IF NOT EXISTS inactivated_at timestamptz,
    ADD CONSTRAINT ck_escort_route_status CHECK (status IN ('DRAFT','READY','INACTIVE')),
    ADD CONSTRAINT ck_escort_route_inactive CHECK ((status = 'INACTIVE') = (inactivated_at IS NOT NULL));
