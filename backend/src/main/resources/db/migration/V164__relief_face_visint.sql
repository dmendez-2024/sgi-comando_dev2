-- VISINT valida el rostro del agente entrante en el relevo: su foto entrant_face se compara con la foto del empleado en DHO.
-- La foto de DHO no se guarda: se consulta al enviar la revisión. Solo queda su huella (reference_sha256) para auditoría.
-- Nunca bloquea el relevo: el resultado se informa en Operación, igual que las fotos del puesto.

-- Qué valida VISINT en cada revisión; se envía en el campo domain (site/face/credential). Las existentes son de sitio (fotos estándar).
ALTER TABLE visual_review ADD COLUMN IF NOT EXISTS validation_type varchar(16) NOT NULL DEFAULT 'SITE';
ALTER TABLE visual_review DROP CONSTRAINT IF EXISTS ck_visual_review_validation_type;
ALTER TABLE visual_review ADD CONSTRAINT ck_visual_review_validation_type CHECK (validation_type IN ('SITE','FACE','CREDENTIAL'));
-- FACE: empleado cuya foto de DHO es la referencia y huella de la foto que se envió en el último intento.
ALTER TABLE visual_review ADD COLUMN IF NOT EXISTS reference_employee_id uuid;
ALTER TABLE visual_review ADD COLUMN IF NOT EXISTS reference_sha256 char(64);

ALTER TABLE task_execution DROP CONSTRAINT IF EXISTS ck_task_execution_type;
ALTER TABLE task_execution ADD CONSTRAINT ck_task_execution_type
  CHECK (execution_type IN ('PATROL_CHECKPOINT_COMPLETED','TASK_EVIDENCE_SUBMITTED','RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED'));

-- Las fotos del relevo (puesto y rostro) comparten relevo (group_id) y Puesto (target_id): se distinguen por la foto de origen.
DROP INDEX IF EXISTS uq_task_execution_group_capture;
CREATE UNIQUE INDEX uq_task_execution_group_capture ON task_execution(instance_country_id, group_id, target_id, capture_no)
  WHERE patrol_execution_id IS NULL AND group_id IS NOT NULL AND execution_type NOT IN ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED');
