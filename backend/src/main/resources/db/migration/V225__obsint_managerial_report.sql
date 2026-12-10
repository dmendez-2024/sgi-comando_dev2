-- Reportería gerencial OBSINT: un corte semanal o mensual, inmutable por versión.
-- Idempotente: si la tabla, los índices, la función o el disparador ya existen, repetir no falla.
-- Los parámetros viven en operational_setting y no se pisan si alguien ya los cambió:
--   obsint.reporting.enabled               true         publicación automática (por defecto encendida)
--   obsint.reporting.catchup_days          21           días hacia atrás que revisa
--   obsint.reporting.proposed_weekly_cut   lunes 07:50  horario propuesto, visible en la pantalla
-- Para apagarla en un ambiente:
--   UPDATE operational_setting SET setting_value='false', updated_by_username='<usuario>', updated_at=now()
--    WHERE setting_key='obsint.reporting.enabled';
CREATE TABLE IF NOT EXISTS obsint_managerial_report (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    periodicity varchar(8) NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL,
    zone_id varchar(64) NOT NULL,
    scope_type varchar(16) NOT NULL,
    scope_key varchar(500) NOT NULL,
    scope_label varchar(400) NOT NULL,
    status varchar(32) NOT NULL,
    report_version integer NOT NULL,
    source_sha256 varchar(64) NOT NULL,
    pdf_sha256 varchar(64) NOT NULL,
    snapshot_json text NOT NULL,
    pdf_bytes bytea NOT NULL,
    generated_at timestamptz NOT NULL,
    cutoff_at timestamptz NOT NULL,
    executed integer NOT NULL,
    yes_count integer NOT NULL,
    no_count integer NOT NULL,
    uncertain_count integer NOT NULL,
    average_seconds integer,
    focus varchar(400) NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_obsint_managerial_report_periodicity') THEN
        ALTER TABLE obsint_managerial_report ADD CONSTRAINT ck_obsint_managerial_report_periodicity CHECK (periodicity IN ('WEEK', 'MONTH'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_obsint_managerial_report_scope') THEN
        ALTER TABLE obsint_managerial_report ADD CONSTRAINT ck_obsint_managerial_report_scope CHECK (scope_type IN ('INSTANCE', 'CLIENT', 'POINT'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_obsint_managerial_report_status') THEN
        ALTER TABLE obsint_managerial_report ADD CONSTRAINT ck_obsint_managerial_report_status CHECK (status IN ('AVAILABLE', 'SIN_VERIFICACIONES', 'INCOMPLETE', 'REPLACED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_obsint_managerial_report_version') THEN
        ALTER TABLE obsint_managerial_report ADD CONSTRAINT ck_obsint_managerial_report_version CHECK (report_version > 0);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS ux_obsint_managerial_report_version
    ON obsint_managerial_report (instance_country_id, periodicity, period_start, scope_key, report_version);
CREATE UNIQUE INDEX IF NOT EXISTS ux_obsint_managerial_report_source
    ON obsint_managerial_report (instance_country_id, periodicity, period_start, scope_key, source_sha256);
CREATE INDEX IF NOT EXISTS ix_obsint_managerial_report_period
    ON obsint_managerial_report (instance_country_id, periodicity, scope_key, period_start DESC);

CREATE OR REPLACE FUNCTION obsint_managerial_report_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (to_jsonb(NEW) - 'status') IS DISTINCT FROM (to_jsonb(OLD) - 'status')
       OR NEW.status <> 'REPLACED' OR OLD.status = 'REPLACED' THEN
        RAISE EXCEPTION 'OBSINT managerial report snapshots and PDFs are immutable';
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS obsint_managerial_report_no_update ON obsint_managerial_report;
CREATE TRIGGER obsint_managerial_report_no_update BEFORE UPDATE ON obsint_managerial_report
    FOR EACH ROW EXECUTE FUNCTION obsint_managerial_report_immutable();

INSERT INTO operational_setting(instance_country_id, setting_key, setting_value, updated_by_username, updated_at)
SELECT c.instance_country_id, v.setting_key, v.setting_value, 'flyway', now()
FROM instance_country_context c
CROSS JOIN (VALUES
    ('obsint.reporting.enabled', 'true'),
    ('obsint.reporting.catchup_days', '21'),
    ('obsint.reporting.proposed_weekly_cut', 'lunes 07:50')
) AS v(setting_key, setting_value)
ON CONFLICT (instance_country_id, setting_key) DO NOTHING;
