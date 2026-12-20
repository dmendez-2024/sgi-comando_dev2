-- Renumeración V246/V247 (sgiComandoDev, 17/12/2026): «escort_route_inactive» se publicó primero como V246 y luego pasó a
-- V247, y V246 quedó para «smc_skill_points». En una base que ya había aplicado la ruta del escolta como V246, Flyway
-- (repair-at-start) realinea esa fila al nombre «smc skill points» y nunca crea sus tablas. Lo mismo con bases de
-- desarrollo que aplicaron «utilization_cut» o «communication_pdf_fields» con los números 246/247 de sus ramas.
-- Esta migración deja el resultado de V246 y V247 aunque su fila de historial apunte a otro script. No hace nada
-- donde ya están aplicadas.

-- V246: puntos de habilidades de SMC.
CREATE TABLE IF NOT EXISTS smc_skill_points_event (
    event_id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    persona_id bigint NOT NULL,
    employee_id uuid NOT NULL,
    cutoff_date date NOT NULL,
    period_id varchar(7) NOT NULL,
    calculated_at timestamptz NOT NULL,
    payload jsonb NOT NULL,
    applied boolean NOT NULL DEFAULT false,
    received_at timestamptz NOT NULL DEFAULT current_timestamp
);
CREATE INDEX IF NOT EXISTS ix_smc_skill_points_person ON smc_skill_points_event(instance_country_id, persona_id, calculated_at DESC);
CREATE TABLE IF NOT EXISTS smc_skill_points_current (
    instance_country_id uuid NOT NULL,
    persona_id bigint NOT NULL,
    employee_id uuid NOT NULL,
    event_id uuid NOT NULL REFERENCES smc_skill_points_event(event_id),
    cutoff_date date NOT NULL,
    period_id varchar(7) NOT NULL,
    calculated_at timestamptz NOT NULL,
    skills jsonb NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT current_timestamp,
    PRIMARY KEY(instance_country_id, persona_id)
);

-- V247: baja lógica de la ruta del escolta (CORE 0062), solo si falta la columna.
DO $$
DECLARE c record;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_schema = current_schema() AND table_name = 'escort_route' AND column_name = 'inactivated_at') THEN
        FOR c IN SELECT conname FROM pg_constraint
                  WHERE conrelid = 'escort_route'::regclass AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%status%' LOOP
            EXECUTE format('ALTER TABLE escort_route DROP CONSTRAINT %I', c.conname);
        END LOOP;
        ALTER TABLE escort_route
            ADD COLUMN inactivated_at timestamptz,
            ADD CONSTRAINT ck_escort_route_status CHECK (status IN ('DRAFT','READY','INACTIVE')),
            ADD CONSTRAINT ck_escort_route_inactive CHECK ((status = 'INACTIVE') = (inactivated_at IS NOT NULL));
    END IF;
END $$;
