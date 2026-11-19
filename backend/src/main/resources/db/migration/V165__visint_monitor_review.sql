-- Consola: las ejecuciones que VISINT marcó como "no cumple" el umbral (visual_review.status = FAILED)
-- llegan a Consola para que el monitorista las revise. Su decisión queda en la misma revisión:
--   CONFIRMED  el monitorista confirma que no cumple (registra la acción correctiva).
--   DISMISSED  el monitorista descarta la alerta: la ejecución sí cumple (VISINT se equivocó).
-- NULL = pendiente de revisión. El resultado de VISINT (result/findings) no se modifica.
-- (V165 está reservado para el registro de sanciones de la rama acordova-sanciones-supervisor.)
ALTER TABLE visual_review ADD COLUMN monitor_decision varchar(16);
ALTER TABLE visual_review ADD COLUMN monitor_comment varchar(1000);
ALTER TABLE visual_review ADD COLUMN monitor_by varchar(160);
ALTER TABLE visual_review ADD COLUMN monitor_role varchar(48);
ALTER TABLE visual_review ADD COLUMN monitor_at timestamptz;
ALTER TABLE visual_review ADD CONSTRAINT ck_visual_review_monitor_decision
    CHECK (monitor_decision IS NULL OR monitor_decision IN ('CONFIRMED','DISMISSED'));
ALTER TABLE visual_review ADD CONSTRAINT ck_visual_review_monitor_complete
    CHECK (monitor_decision IS NULL OR (monitor_by IS NOT NULL AND monitor_at IS NOT NULL AND monitor_comment IS NOT NULL));

CREATE INDEX ix_visual_review_failed ON visual_review(instance_country_id, reviewed_at DESC) WHERE status = 'FAILED';
