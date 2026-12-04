-- Observe states from this migration forward. Never invent historical closing balances.
CREATE TABLE dashboard_critical_history_coverage (
 instance_country_id uuid PRIMARY KEY, history_from timestamptz NOT NULL
);
CREATE TABLE dashboard_critical_case_history (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 instance_country_id uuid NOT NULL, source_type varchar(24) NOT NULL, source_id uuid NOT NULL,
 company_id uuid, client_id uuid, kind varchar(16) NOT NULL,
 is_open boolean NOT NULL, occurred_at timestamptz NOT NULL, recorded_at timestamptz NOT NULL
);
CREATE INDEX ix_dashboard_critical_history_cutoff ON dashboard_critical_case_history(instance_country_id,source_type,source_id,recorded_at DESC,id DESC);

CREATE FUNCTION sgi_record_dashboard_critical(source_name text, payload jsonb, deleted boolean DEFAULT false,
 recorded timestamptz DEFAULT clock_timestamp()) RETURNS void LANGUAGE plpgsql AS $$
DECLARE country uuid=(payload->>'instance_country_id')::uuid; source uuid=(payload->>'id')::uuid;
 company uuid; client uuid; category text; opened boolean; occurred timestamptz; prior record;
BEGIN
 SELECT coalesce((payload->>'company_id')::uuid,p.company_id),s.client_id INTO company,client
 FROM point p JOIN service s ON s.id=p.service_id AND s.instance_country_id=p.instance_country_id
 WHERE p.id=(payload->>'point_id')::uuid AND p.instance_country_id=country;
 company=coalesce(company,(payload->>'company_id')::uuid);
 category=CASE WHEN source_name='PANIC' THEN 'PANIC' ELSE 'INCIDENT' END;
 occurred=coalesce((payload->>'triggered_at')::timestamptz,(payload->>'occurred_at')::timestamptz,(payload->>'created_at')::timestamptz,recorded);
 opened=NOT deleted AND CASE source_name
  WHEN 'PANIC' THEN payload->>'status' IN ('NEW','ACKNOWLEDGED') AND payload->>'resolved_at' IS NULL
  WHEN 'REPORT' THEN payload->>'report_type'='INCIDENT' AND payload->>'severity'='CRITICAL'
   AND payload->>'status' NOT IN ('FINALIZED','CLOSED','RESOLVED','DISCARDED','DRAFT')
   AND coalesce(payload->>'routing_status','') NOT IN ('FINALIZED','CLOSED','RESOLVED')
  ELSE false END;
 -- payload_json is stored as text by the source table.
 IF source_name='NOTIFICATION' THEN
  opened=NOT deleted AND (payload->>'payload_json')::jsonb->>'severity'='CRITICAL'
    AND payload->>'status'='FINALIZED' AND payload->>'operational_report_id' IS NULL;
 END IF;
 SELECT * INTO prior FROM dashboard_critical_case_history WHERE instance_country_id=country AND source_type=source_name AND source_id=source ORDER BY recorded_at DESC,id DESC LIMIT 1;
 IF FOUND AND prior.company_id IS NOT DISTINCT FROM company AND prior.client_id IS NOT DISTINCT FROM client
  AND prior.is_open=coalesce(opened,false) AND prior.occurred_at=occurred THEN RETURN; END IF;
 INSERT INTO dashboard_critical_history_coverage VALUES(country,recorded) ON CONFLICT DO NOTHING;
 INSERT INTO dashboard_critical_case_history(instance_country_id,source_type,source_id,company_id,client_id,kind,is_open,occurred_at,recorded_at)
 VALUES(country,source_name,source,company,client,category,coalesce(opened,false),occurred,recorded);
END $$;

CREATE FUNCTION sgi_dashboard_critical_source_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 PERFORM sgi_record_dashboard_critical(TG_ARGV[0],CASE WHEN TG_OP='DELETE' THEN to_jsonb(OLD) ELSE to_jsonb(NEW) END,TG_OP='DELETE');
 RETURN NULL;
END $$;
CREATE TRIGGER dashboard_critical_panic AFTER INSERT OR UPDATE OR DELETE ON operator_panic_alarm
 FOR EACH ROW EXECUTE FUNCTION sgi_dashboard_critical_source_trigger('PANIC');
CREATE TRIGGER dashboard_critical_report AFTER INSERT OR UPDATE OR DELETE ON operator_operational_report
 FOR EACH ROW EXECUTE FUNCTION sgi_dashboard_critical_source_trigger('REPORT');
CREATE TRIGGER dashboard_critical_notification AFTER INSERT OR UPDATE OR DELETE ON incident_notification
 FOR EACH ROW EXECUTE FUNCTION sgi_dashboard_critical_source_trigger('NOTIFICATION');

CREATE FUNCTION sgi_refresh_dashboard_critical_point(point_id uuid) RETURNS void LANGUAGE plpgsql AS $$
DECLARE row_value record;
BEGIN
 FOR row_value IN SELECT to_jsonb(a) AS value FROM operator_panic_alarm a WHERE a.point_id=sgi_refresh_dashboard_critical_point.point_id LOOP
  PERFORM sgi_record_dashboard_critical('PANIC',row_value.value); END LOOP;
 FOR row_value IN SELECT to_jsonb(a) AS value FROM operator_operational_report a WHERE a.point_id=sgi_refresh_dashboard_critical_point.point_id LOOP
  PERFORM sgi_record_dashboard_critical('REPORT',row_value.value); END LOOP;
 FOR row_value IN SELECT to_jsonb(a) AS value FROM incident_notification a WHERE a.point_id=sgi_refresh_dashboard_critical_point.point_id LOOP
  PERFORM sgi_record_dashboard_critical('NOTIFICATION',row_value.value); END LOOP;
END $$;
CREATE FUNCTION sgi_dashboard_critical_scope_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p record;
BEGIN
 IF TG_TABLE_NAME='point' THEN PERFORM sgi_refresh_dashboard_critical_point(NEW.id);
 ELSE FOR p IN SELECT id FROM point WHERE service_id=NEW.id LOOP PERFORM sgi_refresh_dashboard_critical_point(p.id); END LOOP; END IF;
 RETURN NULL;
END $$;
CREATE TRIGGER dashboard_critical_point_scope AFTER UPDATE OF company_id,service_id ON point FOR EACH ROW EXECUTE FUNCTION sgi_dashboard_critical_scope_trigger();
CREATE TRIGGER dashboard_critical_client_scope AFTER UPDATE OF client_id ON service FOR EACH ROW EXECUTE FUNCTION sgi_dashboard_critical_scope_trigger();

DO $$ DECLARE baseline timestamptz=clock_timestamp(); r record;
BEGIN
 INSERT INTO dashboard_critical_history_coverage SELECT instance_country_id,baseline FROM instance_country_context ON CONFLICT DO NOTHING;
 FOR r IN SELECT to_jsonb(a) AS value FROM operator_panic_alarm a LOOP PERFORM sgi_record_dashboard_critical('PANIC',r.value,false,baseline); END LOOP;
 FOR r IN SELECT to_jsonb(a) AS value FROM operator_operational_report a LOOP PERFORM sgi_record_dashboard_critical('REPORT',r.value,false,baseline); END LOOP;
 FOR r IN SELECT to_jsonb(a) AS value FROM incident_notification a LOOP PERFORM sgi_record_dashboard_critical('NOTIFICATION',r.value,false,baseline); END LOOP;
END $$;
