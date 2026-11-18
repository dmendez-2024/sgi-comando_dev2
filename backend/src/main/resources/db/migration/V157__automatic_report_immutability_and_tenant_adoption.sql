-- Preserve the existing CORE canonical tenant-adoption workflow (V45).
-- Reassociation changes the tenant key, never the historical calculation or PDF.
CREATE OR REPLACE FUNCTION automatic_report_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (to_jsonb(NEW)-'status'-'instance_country_id') IS DISTINCT FROM (to_jsonb(OLD)-'status'-'instance_country_id')
       OR (NEW.status<>OLD.status AND (NEW.status<>'REPLACED' OR OLD.status='REPLACED')) THEN
        RAISE EXCEPTION 'Automatic report snapshots and PDFs are immutable';
    END IF;
    RETURN NEW;
END $$;

CREATE FUNCTION automatic_report_no_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Automatic report snapshots and PDFs cannot be deleted';
END $$;
CREATE TRIGGER automatic_report_no_delete BEFORE DELETE ON automatic_report
    FOR EACH ROW EXECUTE FUNCTION automatic_report_no_delete();
