-- Preserve the exact PH and post minima used to evaluate an assignment.
ALTER TABLE operational_assignment ADD COLUMN compatibility_evidence_json text;
