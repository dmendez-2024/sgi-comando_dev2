-- Consola · Ejecuciones: la subconsulta de observaciones agrupa task_execution por id, patrol_execution_id o group_id
-- (ConsoleExecutionResource.UNION, rama de evidencias VISINT). El brazo group_id no tenía índice utilizable: el único
-- (uq_task_execution_group_capture) es parcial y excluye los relevos, así que Postgres recorría la tabla completa por cada
-- fila y el conteo/export de la Consola tardaba minutos o agotaba la memoria compartida. Con este índice usa BitmapOr.
create index if not exists ix_task_execution_group
    on task_execution (instance_country_id, group_id)
    where group_id is not null;
