-- Historial de activación/desactivación del sorteo por punto, con la justificación escrita de quien lo cambió.
CREATE TABLE IF NOT EXISTS point_draw_config_history (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    point_id uuid NOT NULL REFERENCES point(id),
    enabled boolean NOT NULL,
    reason text NOT NULL,
    post_count integer NOT NULL DEFAULT 0,
    changed_by varchar(255) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_point_draw_config_history_point ON point_draw_config_history (instance_country_id, point_id, created_at DESC);
