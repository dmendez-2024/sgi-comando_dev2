ALTER TABLE employee_operational_snapshot
    ALTER COLUMN id_score SET DEFAULT 0;

UPDATE employee_operational_snapshot
SET id_score = 0
WHERE id_score IS NULL;

ALTER TABLE employee_operational_snapshot
    ALTER COLUMN id_score SET NOT NULL;
