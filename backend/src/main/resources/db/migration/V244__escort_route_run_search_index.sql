-- Seguimiento de escoltas: búsqueda de recorridos por rango de fechas de la compañía (paginada, más recientes primero).
CREATE INDEX IF NOT EXISTS ix_escort_run_started ON escort_route_run(instance_country_id, started_at DESC);
