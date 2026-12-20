-- Cortes automáticos del motor de utilización (DEV-04): 02:00 y 14:00, hora de Ecuador continental (America/Guayaquil).
-- Cada corte calcula una sola vez la utilización de todo el personal activo, de cut_date (00:00) a 56 días, y
-- Recurso Humano y Subutilización leen el último corte OK. Un corte por (instancia, fecha, franja): idempotente; un
-- corte fallido se reintenta hasta 3 veces y mientras tanto se sigue mostrando el último corte OK.
CREATE TABLE IF NOT EXISTS utilization_cut (
    id                  uuid PRIMARY KEY,
    instance_country_id uuid        NOT NULL,
    cut_date            date        NOT NULL,
    slot                varchar(5)  NOT NULL,
    period_start        date        NOT NULL,
    period_end          date        NOT NULL,
    status              varchar(16) NOT NULL,
    attempts            integer     NOT NULL DEFAULT 1,
    started_at          timestamptz NOT NULL,
    finished_at         timestamptz,
    processed           integer     NOT NULL DEFAULT 0,
    failed              integer     NOT NULL DEFAULT 0,
    error_message       text,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT uq_utilization_cut UNIQUE (instance_country_id, cut_date, slot),
    CONSTRAINT ck_utilization_cut_slot CHECK (slot IN ('02:00', '14:00')),
    CONSTRAINT ck_utilization_cut_status CHECK (status IN ('RUNNING', 'OK', 'FAILED'))
);
CREATE INDEX IF NOT EXISTS ix_utilization_cut_status ON utilization_cut (instance_country_id, status, finished_at DESC);

-- Resultado por colaborador de un corte: ShiftUtilization.AgentResult y sus turnos del período, en JSON.
CREATE TABLE IF NOT EXISTS utilization_cut_agent (
    id                  uuid PRIMARY KEY,
    instance_country_id uuid        NOT NULL,
    cut_id              uuid        NOT NULL REFERENCES utilization_cut (id) ON DELETE CASCADE,
    employee_id         uuid        NOT NULL,
    company_id          uuid        NOT NULL,
    status              varchar(32) NOT NULL,
    result_json         text        NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT uq_utilization_cut_agent UNIQUE (cut_id, employee_id)
);
