CREATE TABLE dashboard_human_factor_workforce_snapshot (
    instance_country_id uuid NOT NULL,
    captured_at timestamptz NOT NULL,
    company_id uuid NOT NULL,
    assigned_personnel bigint NOT NULL,
    working_personnel bigint NOT NULL,
    PRIMARY KEY (instance_country_id, captured_at, company_id)
);

CREATE INDEX ix_dashboard_human_factor_workforce_lookup
    ON dashboard_human_factor_workforce_snapshot(instance_country_id, company_id, captured_at DESC);
