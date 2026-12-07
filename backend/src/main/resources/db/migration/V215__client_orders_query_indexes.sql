-- Índices de la consulta de órdenes de la API del CCC (IF04 /api/v1/client/orders, ClientOrderQueries).
-- Con alcance nacional y 8 días, la consulta superaba el statement_timeout (15 s) en producción y el CCC quedaba sin
-- foto operativa. Cada índice cubre un filtro que antes no tenía índice utilizable.
--
-- Sin CONCURRENTLY a propósito: Flyway deja abierta la transacción de su bloqueo (postgresql.transactional.lock) y un
-- CREATE INDEX CONCURRENTLY espera a todas las transacciones abiertas de la base: se queda esperando para siempre y el
-- backend no arranca (probado). En desarrollo y pruebas las tablas son pequeñas y el índice se crea al instante.
-- PRODUCCIÓN: antes de desplegar, el DBA crea estos mismos índices con CONCURRENTLY
-- (docs/sql/V215_client_orders_indexes_concurrently.sql) para no bloquear las escrituras de los operadores. Con
-- IF NOT EXISTS, al arrancar Flyway los encuentra creados y esta migración no hace nada.

-- CONSIGNMENT_SLOT: «sin foto de evidencia en su ventana». Por cada consigna de la agenda se buscaba en task_execution
-- solo por instancia y hora (ix_task_execution_post_time sin post_id): todas las capturas del país en la ventana.
CREATE INDEX IF NOT EXISTS ix_task_execution_consignment_evidence_shift
    ON task_execution (instance_country_id, shift_occurrence_id, target_id)
    WHERE target_type = 'CONSIGNMENT_EVIDENCE';

-- CONSIGNMENT: filtra coalesce(executed_at, confirmed_at) con result <> 'NO_APLICA'. ix_compliance_inbox_time (V187)
-- tiene la misma expresión pero solo para result = 'CUMPLIDA', y no sirve para este filtro.
CREATE INDEX IF NOT EXISTS ix_consignment_compliance_client_orders_time
    ON consignment_compliance (instance_country_id, (coalesce(executed_at, confirmed_at)))
    WHERE result <> 'NO_APLICA';

-- OMISSION: filtra window_start; solo había índice por created_at (V149) y el único de (asignación, definición, ventana).
CREATE INDEX IF NOT EXISTS ix_shift_patrol_omission_window
    ON operator_shift_patrol_omission (instance_country_id, window_start);

-- PATROL con ocurrencia: la consulta entra por la ventana de la ocurrencia y busca su ejecución.
-- ix_patrol_occurrence_due empieza por status y no sirve para un rango de window_start sin estado.
CREATE INDEX IF NOT EXISTS ix_patrol_occurrence_window
    ON patrol_occurrence (instance_country_id, window_start);

CREATE INDEX IF NOT EXISTS ix_patrol_execution_occurrence
    ON patrol_execution (instance_country_id, occurrence_id)
    WHERE occurrence_id IS NOT NULL;
