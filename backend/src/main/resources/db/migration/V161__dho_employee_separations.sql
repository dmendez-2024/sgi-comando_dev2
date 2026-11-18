-- Keep legacy departure rows and attach DHO's business identifier when received.
ALTER TABLE employee_separation_event
    ADD COLUMN source_separation_id VARCHAR(160),
    ADD COLUMN due_to_point_closure BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN source_payload_hash VARCHAR(64);

UPDATE employee_separation_event
SET due_to_point_closure = TRUE
WHERE separation_reason = 'POINT_CLOSURE';

CREATE UNIQUE INDEX ux_employee_separation_dho_id
    ON employee_separation_event(instance_country_id, source_separation_id)
    WHERE source_separation_id IS NOT NULL;

CREATE INDEX ix_employee_separation_employee_date
    ON employee_separation_event(instance_country_id, employee_id, effective_at);

CREATE TABLE dho_employee_separation_receipt (
    id UUID PRIMARY KEY,
    instance_country_id UUID NOT NULL,
    idempotency_key VARCHAR(160) NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    separation_id VARCHAR(160) NOT NULL,
    processing_status VARCHAR(32) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE(instance_country_id, idempotency_key)
);
