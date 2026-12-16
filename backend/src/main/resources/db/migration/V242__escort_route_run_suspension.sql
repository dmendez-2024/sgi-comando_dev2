-- Mi Ruta: suspender y reanudar un recorrido (CORE 0060 y 0061) y cierre con observación (0059).
-- Un recorrido suspendido sigue abierto: el escolta no puede iniciar otro hasta reanudarlo o finalizarlo.

DO $$
DECLARE c record;
BEGIN
    FOR c IN SELECT conname FROM pg_constraint WHERE conrelid = 'escort_route_run'::regclass AND contype = 'c' LOOP
        EXECUTE format('ALTER TABLE escort_route_run DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;

ALTER TABLE escort_route_run
    ADD COLUMN suspended_at timestamptz,
    ADD COLUMN paused_seconds bigint NOT NULL DEFAULT 0,
    ADD COLUMN completed boolean,
    ADD COLUMN observation varchar(500),
    ADD CONSTRAINT ck_escort_run_status CHECK (status IN ('ACTIVE','SUSPENDED','FINISHED')),
    ADD CONSTRAINT ck_escort_run_state CHECK (
        (status = 'ACTIVE' AND finished_at IS NULL AND suspended_at IS NULL)
        OR (status = 'SUSPENDED' AND finished_at IS NULL AND suspended_at IS NOT NULL)
        OR (status = 'FINISHED' AND finished_at IS NOT NULL AND suspended_at IS NULL)),
    ADD CONSTRAINT ck_escort_run_paused_seconds CHECK (paused_seconds >= 0),
    -- Un recorrido cerrado sin completar exige la observación del escolta.
    ADD CONSTRAINT ck_escort_run_observation CHECK (completed IS DISTINCT FROM false OR observation IS NOT NULL);

DROP INDEX IF EXISTS ux_escort_active_run_per_employee;
CREATE UNIQUE INDEX ux_escort_open_run_per_employee
    ON escort_route_run(instance_country_id, employee_id) WHERE status IN ('ACTIVE','SUSPENDED');

-- Historial de pausas: una fila por suspensión; resumed_at queda vacío mientras dura.
CREATE TABLE escort_route_run_pause (
    run_id uuid NOT NULL REFERENCES escort_route_run(id),
    suspended_at timestamptz NOT NULL,
    resumed_at timestamptz,
    reason varchar(200),
    received_at timestamptz NOT NULL DEFAULT now(),
    resumed_received_at timestamptz,
    PRIMARY KEY (run_id, suspended_at),
    CHECK (resumed_at IS NULL OR resumed_at >= suspended_at)
);
CREATE UNIQUE INDEX ux_escort_run_open_pause ON escort_route_run_pause(run_id) WHERE resumed_at IS NULL;
