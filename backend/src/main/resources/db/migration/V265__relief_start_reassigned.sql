-- Turno reasignado: la asignación conserva su id y cambia de agente. El inicio de relevo del agente anterior se guarda
-- aquí cuando el nuevo agente inicia el suyo, para que cada uno use su propio reliefId y sus propias fotos.
-- operator_relief_start sigue teniendo un solo inicio por asignación (el del agente vigente): no cambian sus consultas.
CREATE TABLE IF NOT EXISTS operator_relief_start_replaced (
 replaced_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 replaced_at timestamptz NOT NULL DEFAULT current_timestamp,
 replaced_by_employee_id uuid NOT NULL,
 id uuid NOT NULL,
 instance_country_id uuid NOT NULL,
 assignment_id uuid NOT NULL REFERENCES operational_assignment(id),
 post_id uuid,
 coordination_post_id uuid,
 shift_occurrence_id uuid NOT NULL,
 employee_id uuid NOT NULL,
 username varchar(160) NOT NULL,
 device_id varchar(120) NOT NULL,
 batch_id uuid NOT NULL,
 correlation_id uuid NOT NULL,
 expected_outgoing_employee_id uuid,
 started_at timestamptz NOT NULL,
 received_at timestamptz NOT NULL,
 latitude double precision,
 longitude double precision,
 accuracy_m double precision,
 payload_json text NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_operator_relief_start_replaced ON operator_relief_start_replaced(instance_country_id, assignment_id);
