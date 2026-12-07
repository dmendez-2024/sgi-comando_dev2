-- Índices de V215 y V216 (consulta de órdenes IF04 /api/v1/client/orders y /orders/summary) creados SIN bloquear
-- escrituras. Ejecutar en PRODUCCIÓN ANTES de desplegar la versión de Comando que trae V215/V216. Con los índices ya
-- creados, esas migraciones (CREATE INDEX IF NOT EXISTS) no hacen nada al arrancar.
--
-- Uso (psql, fuera de transacción: NO envolver en BEGIN/COMMIT, CONCURRENTLY no se permite dentro de una):
--   psql -h <host> -U <usuario_ddl> -d <base_comando> -v ON_ERROR_STOP=1 -f V215_client_orders_indexes_concurrently.sql
--
-- Cada índice lee la tabla completa sin bloquear INSERT/UPDATE; puede tardar minutos en tablas grandes.
-- Si uno se interrumpe queda INVALID (ver la consulta del final): DROP INDEX CONCURRENTLY <nombre>; y volver a correr.
\timing on
set statement_timeout = 0;

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_task_execution_consignment_evidence_shift
    ON task_execution (instance_country_id, shift_occurrence_id, target_id)
    WHERE target_type = 'CONSIGNMENT_EVIDENCE';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_consignment_compliance_client_orders_time
    ON consignment_compliance (instance_country_id, (coalesce(executed_at, confirmed_at)))
    WHERE result <> 'NO_APLICA';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_shift_patrol_omission_window
    ON operator_shift_patrol_omission (instance_country_id, window_start);

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_patrol_occurrence_window
    ON patrol_occurrence (instance_country_id, window_start);

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_patrol_execution_occurrence
    ON patrol_execution (instance_country_id, occurrence_id)
    WHERE occurrence_id IS NOT NULL;

-- V216: turnos que tocan el rango (ClientOrderQueries.ASSIGNED_SHIFTS), por fin de turno.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_shift_occurrence_required_ends
    ON shift_occurrence (instance_country_id, ends_at)
    WHERE required;

-- Comprobación: deben salir los 6 índices con valido = true.
select c.relname as indice, i.indisvalid as valido, pg_size_pretty(pg_relation_size(c.oid)) as tamano
from pg_index i join pg_class c on c.oid = i.indexrelid
where c.relname in ('ix_task_execution_consignment_evidence_shift', 'ix_consignment_compliance_client_orders_time',
                    'ix_shift_patrol_omission_window', 'ix_patrol_occurrence_window', 'ix_patrol_execution_occurrence',
                    'ix_shift_occurrence_required_ends')
order by 1;
