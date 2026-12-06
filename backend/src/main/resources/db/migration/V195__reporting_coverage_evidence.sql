-- Confirmed coverage gaps used by SGI-REP-001. This table does not infer absences
-- from missing activity; rows must come from an approved operational source.

CREATE TABLE IF NOT EXISTS reporting_coverage_event (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    company_id uuid NOT NULL REFERENCES company(id),
    point_id uuid NOT NULL REFERENCES point(id),
    post_id uuid NOT NULL REFERENCES post(id),
    shift_occurrence_id uuid NOT NULL REFERENCES shift_occurrence(id),
    assignment_id uuid REFERENCES operational_assignment(id),
    absence_confirmed boolean NOT NULL DEFAULT false,
    absence_confirmed_at timestamptz,
    uncovered_from timestamptz NOT NULL,
    uncovered_to timestamptz,
    replacement_relief_event_id uuid REFERENCES relief_event(id),
    critical_post boolean NOT NULL DEFAULT false,
    source_type varchar(40) NOT NULL,
    source_event_id varchar(160) NOT NULL,
    source_payload_hash varchar(64),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_reporting_coverage_interval CHECK (uncovered_to IS NULL OR uncovered_to >= uncovered_from),
    CONSTRAINT ck_reporting_coverage_absence CHECK (NOT absence_confirmed OR absence_confirmed_at IS NOT NULL),
    CONSTRAINT uq_reporting_coverage_source UNIQUE(instance_country_id,source_type,source_event_id)
);


CREATE INDEX IF NOT EXISTS ix_reporting_coverage_company_time
    ON reporting_coverage_event(instance_country_id,company_id,uncovered_from,uncovered_to);
CREATE INDEX IF NOT EXISTS ix_reporting_coverage_shift
    ON reporting_coverage_event(instance_country_id,shift_occurrence_id);
CREATE INDEX IF NOT EXISTS ix_reporting_coverage_assignment
    ON reporting_coverage_event(instance_country_id,assignment_id)
    WHERE assignment_id IS NOT NULL;
