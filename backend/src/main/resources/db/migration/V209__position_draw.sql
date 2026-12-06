-- Sorteo automático de puestos por punto.
-- Sin fila en point_draw_config el sorteo está apagado (valor por defecto del sistema).
CREATE TABLE IF NOT EXISTS point_draw_config (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    point_id uuid NOT NULL REFERENCES point(id),
    enabled boolean NOT NULL DEFAULT false,
    enabled_at timestamptz,
    version integer NOT NULL DEFAULT 1,
    updated_by varchar(255) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (instance_country_id, point_id)
);

CREATE TABLE IF NOT EXISTS point_draw_post (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    point_id uuid NOT NULL REFERENCES point(id),
    post_id uuid NOT NULL REFERENCES post(id),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (instance_country_id, point_id, post_id)
);

-- Un resultado definitivo por punto y relevo. El UNIQUE es la protección final contra duplicados concurrentes.
CREATE TABLE IF NOT EXISTS shift_draw (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    point_id uuid NOT NULL REFERENCES point(id),
    relevo_key varchar(64) NOT NULL,
    assignment_plan_id uuid REFERENCES assignment_plan(id),
    status varchar(16) NOT NULL CHECK (status IN ('APPLIED','SKIPPED')),
    reason text,
    executed_at timestamptz NOT NULL,
    relevo_starts_at timestamptz NOT NULL,
    config_version integer,
    slot_count integer NOT NULL DEFAULT 0,
    executed_by varchar(255) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (instance_country_id, point_id, relevo_key)
);
CREATE INDEX IF NOT EXISTS ix_shift_draw_plan ON shift_draw(instance_country_id, assignment_plan_id);

CREATE TABLE IF NOT EXISTS shift_draw_entry (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    draw_id uuid NOT NULL REFERENCES shift_draw(id),
    employee_id uuid NOT NULL,
    from_shift_id uuid NOT NULL REFERENCES shift_occurrence(id),
    from_post_id uuid NOT NULL REFERENCES post(id),
    to_shift_id uuid NOT NULL REFERENCES shift_occurrence(id),
    to_post_id uuid NOT NULL REFERENCES post(id),
    assignment_id uuid NOT NULL REFERENCES operational_assignment(id),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_shift_draw_entry_draw ON shift_draw_entry(instance_country_id, draw_id);
CREATE INDEX IF NOT EXISTS ix_shift_draw_entry_assignment ON shift_draw_entry(instance_country_id, assignment_id);
