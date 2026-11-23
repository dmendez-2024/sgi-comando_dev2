CREATE TABLE operator_panic_alarm (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    assignment_id uuid NOT NULL,
    employee_id uuid NOT NULL,
    company_id uuid,
    point_id uuid NOT NULL,
    post_id uuid NOT NULL,
    username varchar(160) NOT NULL,
    triggered_at timestamptz NOT NULL,
    status varchar(24) NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW','ACKNOWLEDGED','RESOLVED')),
    acknowledged_at timestamptz,
    acknowledged_by varchar(160),
    resolved_at timestamptz,
    resolved_by varchar(160),
    resolution_note varchar(1000),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE INDEX ix_operator_panic_alarm_scope ON operator_panic_alarm(instance_country_id, company_id, triggered_at DESC);
CREATE INDEX ix_operator_panic_alarm_status ON operator_panic_alarm(instance_country_id, status, triggered_at DESC);
