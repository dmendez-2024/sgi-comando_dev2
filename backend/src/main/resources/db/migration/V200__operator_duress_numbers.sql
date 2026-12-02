CREATE TABLE operator_duress_number (
  id uuid PRIMARY KEY,
  instance_country_id uuid NOT NULL,
  post_id uuid NOT NULL,
  assignment_id uuid NOT NULL,
  operating_date date NOT NULL,
  number_value smallint NOT NULL CHECK (number_value BETWEEN 1 AND 20),
  created_at timestamptz NOT NULL DEFAULT current_timestamp,
  CONSTRAINT uq_operator_duress_assignment UNIQUE (instance_country_id, assignment_id),
  CONSTRAINT uq_operator_duress_post_day_number UNIQUE (instance_country_id, post_id, operating_date, number_value)
);

CREATE INDEX ix_operator_duress_post_day
  ON operator_duress_number(instance_country_id, post_id, operating_date);
