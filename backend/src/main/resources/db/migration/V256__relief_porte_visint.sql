-- VISINT Porte (domain=uniform): uniforme y presentación del agente entrante con su foto de frente (entrant_full) y de
-- perfil (entrant_side). No lleva fotos de referencia ni umbral: los controla VISINT. Nunca bloquea el relevo.
-- Apagada por defecto: se enciende con visint.relief_uniform.enabled='true' en operational_setting.

ALTER TABLE visual_review DROP CONSTRAINT IF EXISTS ck_visual_review_validation_type;
ALTER TABLE visual_review ADD CONSTRAINT ck_visual_review_validation_type CHECK (validation_type IN ('SITE','FACE','CREDENTIAL','UNIFORM'));
-- Bloque "uniform" de la respuesta de VISINT (puntos revisados e incumplimientos), tal como llegó.
ALTER TABLE visual_review ADD COLUMN IF NOT EXISTS detail_json text;

ALTER TABLE task_execution DROP CONSTRAINT IF EXISTS ck_task_execution_type;
ALTER TABLE task_execution ADD CONSTRAINT ck_task_execution_type
  CHECK (execution_type IN ('PATROL_CHECKPOINT_COMPLETED','TASK_EVIDENCE_SUBMITTED','RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED','RELIEF_UNIFORM_CAPTURED'));

DROP INDEX IF EXISTS uq_task_execution_group_capture;
CREATE UNIQUE INDEX uq_task_execution_group_capture ON task_execution(instance_country_id, group_id, target_id, capture_no)
  WHERE patrol_execution_id IS NULL AND group_id IS NOT NULL
    AND execution_type NOT IN ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED','RELIEF_UNIFORM_CAPTURED');
