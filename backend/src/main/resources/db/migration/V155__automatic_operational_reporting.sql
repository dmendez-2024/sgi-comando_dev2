-- SGI-REP-001 v2.1. Jobs are mutable; calculation snapshots and PDF bytes are immutable.
CREATE TABLE automatic_report_job (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    report_code varchar(16) NOT NULL CHECK (report_code IN ('REP-T-NAC','REP-T-CIA','REP-S-NAC')),
    company_id uuid REFERENCES company(id),
    scope_key varchar(40) NOT NULL,
    operational_date date NOT NULL,
    shift_type varchar(8) NOT NULL CHECK (shift_type IN ('DAY','NIGHT','WEEK')),
    scheduled_at timestamptz NOT NULL,
    status varchar(16) NOT NULL DEFAULT 'PENDING',
    next_attempt_at timestamptz NOT NULL,
    attempts integer NOT NULL DEFAULT 0,
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(instance_country_id,report_code,scope_key,operational_date,shift_type),
    CHECK ((report_code='REP-T-CIA' AND company_id IS NOT NULL AND scope_key=company_id::text)
        OR (report_code<>'REP-T-CIA' AND company_id IS NULL AND scope_key='NATIONAL'))
);
CREATE INDEX ix_automatic_report_due ON automatic_report_job(status,next_attempt_at);

CREATE TABLE automatic_report (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    job_id uuid NOT NULL REFERENCES automatic_report_job(id),
    report_version integer NOT NULL CHECK (report_version>0),
    calculation_snapshot_id uuid NOT NULL UNIQUE,
    snapshot_json text NOT NULL,
    source_sha256 varchar(64) NOT NULL,
    pdf_sha256 varchar(64) NOT NULL,
    pdf_bytes bytea NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('AVAILABLE','INCOMPLETE','REPLACED')),
    generated_at timestamptz NOT NULL,
    UNIQUE(job_id,report_version)
);
CREATE INDEX ix_automatic_report_tenant ON automatic_report(instance_country_id,generated_at DESC);
CREATE FUNCTION automatic_report_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (to_jsonb(NEW)-'status') IS DISTINCT FROM (to_jsonb(OLD)-'status')
       OR NEW.status<>'REPLACED' OR OLD.status='REPLACED' THEN
        RAISE EXCEPTION 'Automatic report snapshots and PDFs are immutable';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER automatic_report_no_update BEFORE UPDATE ON automatic_report
    FOR EACH ROW EXECUTE FUNCTION automatic_report_immutable();
