CREATE TABLE operator_duress_alert (
  id uuid PRIMARY KEY,
  instance_country_id uuid NOT NULL,
  assignment_id uuid NOT NULL,
  employee_id uuid NOT NULL,
  point_id uuid NOT NULL,
  post_id uuid NOT NULL,
  challenge_id uuid NOT NULL,
  outcome varchar(16) NOT NULL CHECK (outcome IN ('INCORRECT', 'TIMEOUT')),
  triggered_at timestamptz NOT NULL,
  received_at timestamptz NOT NULL DEFAULT current_timestamp,
  username varchar(160) NOT NULL,
  CONSTRAINT uq_operator_duress_challenge UNIQUE (instance_country_id, assignment_id, challenge_id)
);

CREATE INDEX ix_operator_duress_alert_post_time
  ON operator_duress_alert(instance_country_id, post_id, triggered_at DESC);

-- La Consola gestiona la alerta crítica con el mismo flujo de reconocimiento y resolución que Pánico.
ALTER TABLE operator_panic_alarm
  ADD COLUMN source_type varchar(16) NOT NULL DEFAULT 'PANIC'
    CHECK (source_type IN ('PANIC','DURESS')),
  ADD COLUMN duress_outcome varchar(16)
    CHECK (duress_outcome IN ('INCORRECT','TIMEOUT'));
