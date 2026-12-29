-- Envío al STC nuevo (CM_STC): lo último que el STC aceptó de cada caso. Solo la usa CmStcPublisher.
CREATE TABLE cm_stc_delivery (
 instance_country_id uuid NOT NULL,
 external_id varchar(80) NOT NULL,
 state_json jsonb NOT NULL DEFAULT '{}'::jsonb,
 data_hash varchar(64),
 open boolean NOT NULL DEFAULT true,
 started_at timestamptz NOT NULL,
 sent_at timestamptz,
 checked_at timestamptz NOT NULL DEFAULT current_timestamp,
 last_error varchar(500),
 next_attempt_at timestamptz,
 PRIMARY KEY (instance_country_id, external_id)
);
CREATE INDEX ix_cm_stc_delivery_checked ON cm_stc_delivery(instance_country_id, checked_at);
