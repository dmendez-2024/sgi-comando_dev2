-- La evaluación conserva la decisión explícita del Supervisor y la criticidad.
-- Las sanciones históricas no tenían criticidad; permanecen con valor NULL.
ALTER TABLE supervisor_evaluation ADD COLUMN sanction_applies boolean;
ALTER TABLE supervisor_evaluation ADD COLUMN sanction_severity varchar(10);
UPDATE supervisor_evaluation
SET sanction_applies = sanction_description IS NOT NULL AND btrim(sanction_description) <> '';
ALTER TABLE supervisor_evaluation ALTER COLUMN sanction_applies SET NOT NULL;
ALTER TABLE supervisor_evaluation ALTER COLUMN sanction_applies SET DEFAULT false;
ALTER TABLE supervisor_evaluation ADD CONSTRAINT ck_supervisor_sanction_severity
  CHECK (sanction_severity IS NULL OR sanction_severity IN ('LOW','MEDIUM','HIGH'));
