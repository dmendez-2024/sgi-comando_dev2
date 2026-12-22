-- Bloque rotation.cca del catálogo comercial de CRM (Ciclo Completo de Asignación, respuestas del 21/12/2026).
-- Asignaciones repite lo asignado cada cca_cycle_days cuando la plantilla está verificada (cca_status
-- verified_template o virtual_pool); con pending o sin cca, cada cycle_length_days.
-- cca_restart_day es siempre cca_cycle_days + 1. cca_roles son roles teóricos, no personas. cca_reason solo llega
-- con pending. Todo se guarda tal como llega.
ALTER TABLE post_planning_cycle_snapshot
  ADD COLUMN IF NOT EXISTS cca_status varchar(40),
  ADD COLUMN IF NOT EXISTS cca_cycle_days integer,
  ADD COLUMN IF NOT EXISTS cca_restart_day integer,
  ADD COLUMN IF NOT EXISTS cca_roles integer,
  ADD COLUMN IF NOT EXISTS cca_policy varchar(120),
  ADD COLUMN IF NOT EXISTS cca_reason text;

-- Una base de pruebas pudo recibir cca_policy con 40 caracteres; "Alternancia de franjas después del descanso" no cabe.
ALTER TABLE post_planning_cycle_snapshot ALTER COLUMN cca_policy TYPE varchar(120);

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_post_planning_cycle_snapshot_cca_cycle_days') THEN
    ALTER TABLE post_planning_cycle_snapshot
      ADD CONSTRAINT ck_post_planning_cycle_snapshot_cca_cycle_days
      CHECK (cca_cycle_days IS NULL OR cca_cycle_days BETWEEN 1 AND 366);
  END IF;
END $$;
