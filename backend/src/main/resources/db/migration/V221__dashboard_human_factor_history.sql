CREATE TABLE dashboard_human_factor_snapshot (
    instance_country_id uuid NOT NULL,
    captured_at timestamptz NOT NULL,
    company_id uuid NOT NULL,
    client_id uuid NOT NULL,
    required_personnel numeric(12,2) NOT NULL,
    PRIMARY KEY (instance_country_id, captured_at, company_id, client_id)
);

CREATE INDEX ix_dashboard_human_factor_snapshot_lookup
    ON dashboard_human_factor_snapshot(instance_country_id, company_id, client_id, captured_at DESC);
