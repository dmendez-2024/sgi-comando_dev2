-- IF04 · Mapa de patrullas del CCC (GET /api/v1/client/points/{pointId}/patrol-map):
-- última patrulla cerrada y patrullas cerradas de una ventana por fecha de cierre, y sus marcaciones de Hito.
CREATE INDEX IF NOT EXISTS ix_patrol_execution_finished
 ON patrol_execution(instance_country_id, finished_at DESC, id) WHERE finished_at IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_patrol_checkpoint_execution_run
 ON patrol_checkpoint_execution(instance_country_id, patrol_execution_id);
