-- Eventos inmutables y último PH aplicado, independientes del índice de desempeño.
CREATE TABLE smc_skill_points_event (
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
CREATE INDEX ix_smc_skill_points_person ON smc_skill_points_event(instance_country_id, persona_id, calculated_at DESC);
CREATE TABLE smc_skill_points_current (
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
