-- Auditoría e idempotencia del índice recibido; score original se conserva en escala 0–100.
CREATE TABLE smc_performance_index_event (
 event_id uuid PRIMARY KEY,
 instance_country_id uuid NOT NULL,
 persona_id bigint NOT NULL,
 employee_id uuid NOT NULL,
 period_id varchar(7) NOT NULL,
 period_status varchar(16) NOT NULL,
 score numeric(4,1) NOT NULL CHECK (score BETWEEN 0 AND 100),
 calculated_at timestamptz NOT NULL,
 reason varchar(30) NOT NULL,
 payload jsonb NOT NULL,
 applied boolean NOT NULL,
 received_at timestamptz NOT NULL DEFAULT current_timestamp
);
CREATE INDEX ix_smc_performance_person ON smc_performance_index_event(instance_country_id,persona_id,calculated_at DESC);
