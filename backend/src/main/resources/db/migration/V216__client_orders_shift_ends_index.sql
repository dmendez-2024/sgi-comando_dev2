-- Turnos que tocan un rango (IF04 /api/v1/client/orders y /orders/summary, ClientOrderQueries.ASSIGNED_SHIFTS):
-- starts_at < :to and ends_at > :from. ix_shift_occurrence_time_window empieza por starts_at y solo acota por arriba,
-- así que recorría toda la historia de turnos. Por ends_at, el rango queda en los turnos que terminan después de :from
-- (los de la ventana más los futuros ya publicados).
--
-- Sin CONCURRENTLY por la misma razón que V215 (el bloqueo de Flyway). PRODUCCIÓN: el DBA lo crea antes con
-- CONCURRENTLY (docs/sql/V215_client_orders_indexes_concurrently.sql) y esta migración no hace nada.
CREATE INDEX IF NOT EXISTS ix_shift_occurrence_required_ends
    ON shift_occurrence (instance_country_id, ends_at)
    WHERE required;
