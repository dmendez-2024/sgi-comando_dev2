-- Bandeja independiente: una revisión inmutable por departamento y período.
CREATE TABLE smc_department_delivery (
 id uuid PRIMARY KEY,
 instance_country_id uuid NOT NULL,
 department varchar(200) NOT NULL,
 period_id varchar(7) NOT NULL,
 revision integer NOT NULL CHECK (revision > 0),
 event_id uuid NOT NULL UNIQUE,
 payload_json jsonb NOT NULL,
 totals_json jsonb NOT NULL,
 status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','SENT','REJECTED')),
 attempts integer NOT NULL DEFAULT 0,
 last_status_code integer,
 last_error varchar(1000),
 smc_metric_id varchar(64),
 next_attempt_at timestamptz NOT NULL DEFAULT current_timestamp,
 created_at timestamptz NOT NULL DEFAULT current_timestamp,
 sent_at timestamptz,
 UNIQUE(instance_country_id,department,period_id,revision)
);
CREATE INDEX ix_smc_department_pending ON smc_department_delivery(instance_country_id,next_attempt_at) WHERE status='PENDING';
