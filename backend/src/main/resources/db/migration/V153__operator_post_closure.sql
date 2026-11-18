CREATE TABLE operator_post_closure (
  id uuid PRIMARY KEY,
  instance_country_id uuid NOT NULL,
  assignment_id uuid NOT NULL REFERENCES operational_assignment(id),
  shift_occurrence_id uuid NOT NULL REFERENCES shift_occurrence(id),
  post_id uuid NOT NULL REFERENCES post(id),
  employee_id uuid NOT NULL,
  username varchar(255) NOT NULL,
  confirmed_at timestamptz NOT NULL,
  scheduled_end_at timestamptz NOT NULL,
  inventory_notes text NOT NULL,
  post_condition text NOT NULL,
  consignments_notes text NOT NULL,
  novelties_notes text NOT NULL,
  observations text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT current_timestamp,
  UNIQUE (instance_country_id, assignment_id)
);
CREATE INDEX ix_operator_post_closure_post_time ON operator_post_closure(instance_country_id, post_id, confirmed_at DESC);
