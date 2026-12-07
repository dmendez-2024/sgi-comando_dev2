-- Acelera la evaluación de servicio por turno que usa el Dashboard.
-- Cada índice conserva el aislamiento por país y la ventana temporal usada por la consulta.
CREATE INDEX IF NOT EXISTS ix_relief_event_shift_execution
    ON relief_event(instance_country_id, shift_occurrence_id, executed_at)
    WHERE executed_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_relief_event_post_planned
    ON relief_event(instance_country_id, post_id, planned_at)
    WHERE shift_occurrence_id IS NULL;

CREATE INDEX IF NOT EXISTS ix_operational_assignment_shift_status
    ON operational_assignment(instance_country_id, shift_occurrence_id, status);

CREATE INDEX IF NOT EXISTS ix_task_execution_shift_status_time
    ON task_execution(instance_country_id, shift_occurrence_id, status, executed_at);

CREATE INDEX IF NOT EXISTS ix_patrol_execution_assignment_started
    ON patrol_execution(instance_country_id, assignment_id, started_at);

CREATE INDEX IF NOT EXISTS ix_operator_report_assignment_occurred
    ON operator_operational_report(instance_country_id, assignment_id, occurred_at);
