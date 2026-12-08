-- Idempotente: se puede re-ejecutar (ADD COLUMN IF NOT EXISTS).
-- Estado del turno en la publicación vigente cuando se guardó el cambio del Borrador. El Borrador queda obsoleto solo si
-- alguno de SUS turnos cambió después (otro agente, otro horario, retirado del plan); los cambios en otros turnos de la
-- semana (coberturas, sorteo, adelantos, liberaciones) ya no lo invalidan. Filas antiguas: base_captured=false, conservan
-- la verificación anterior de la semana completa.
ALTER TABLE assignment_revision_entry ADD COLUMN IF NOT EXISTS base_captured boolean NOT NULL DEFAULT false;
ALTER TABLE assignment_revision_entry ADD COLUMN IF NOT EXISTS base_employee_id uuid;
ALTER TABLE assignment_revision_entry ADD COLUMN IF NOT EXISTS base_starts_at timestamptz;
ALTER TABLE assignment_revision_entry ADD COLUMN IF NOT EXISTS base_ends_at timestamptz;
