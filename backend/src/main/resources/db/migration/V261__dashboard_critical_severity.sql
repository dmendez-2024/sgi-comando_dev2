-- Incidentes críticos abiertos (dashboard): la cohorte cuenta reportes de tipo INCIDENT con severidad CRITICAL o HIGH.
-- Antes contaba cualquier reporte, sin importar tipo ni severidad (los relevos no registrados y los hallazgos entraban).
-- Los reportes que no son INCIDENT pasan a kind='OTHER' y quedan fuera. La severidad se guarda en el historial.

ALTER TABLE dashboard_critical_case_history ADD COLUMN IF NOT EXISTS severity varchar(16);

-- Versiones anteriores: se toma la severidad y el tipo actuales de la fuente. Una severidad que cambió antes de esta
-- migración no se reconstruye; el historial anterior conserva lo que se registró entonces.
UPDATE dashboard_critical_case_history h SET severity='CRITICAL' WHERE h.source_type='PANIC';
UPDATE dashboard_critical_case_history h SET severity=upper(r.severity), kind=CASE WHEN r.report_type='INCIDENT' THEN 'INCIDENT' ELSE 'OTHER' END
  FROM operator_operational_report r WHERE h.source_type='REPORT' AND r.id=h.source_id;
UPDATE dashboard_critical_case_history h SET severity=upper(n.payload_json::jsonb->>'severity')
  FROM incident_notification n WHERE h.source_type='NOTIFICATION' AND n.id=h.source_id;

CREATE OR REPLACE FUNCTION sgi_record_dashboard_critical(source_name text, payload jsonb, deleted boolean DEFAULT false,
 recorded timestamptz DEFAULT clock_timestamp()) RETURNS void LANGUAGE plpgsql AS $$
DECLARE country uuid=(payload->>'instance_country_id')::uuid; source uuid=(payload->>'id')::uuid;
 company uuid; client uuid; category text; opened boolean; occurred timestamptz; sev text; prior record;
BEGIN
 SELECT coalesce((payload->>'company_id')::uuid,p.company_id),s.client_id INTO company,client
 FROM point p JOIN service s ON s.id=p.service_id AND s.instance_country_id=p.instance_country_id
 WHERE p.id=(payload->>'point_id')::uuid AND p.instance_country_id=country;
 company=coalesce(company,(payload->>'company_id')::uuid);
 category=CASE WHEN source_name='PANIC' THEN 'PANIC'
  WHEN source_name='REPORT' AND payload->>'report_type'<>'INCIDENT' THEN 'OTHER' ELSE 'INCIDENT' END;
 occurred=coalesce((payload->>'triggered_at')::timestamptz,(payload->>'occurred_at')::timestamptz,(payload->>'created_at')::timestamptz,recorded);
 sev=CASE WHEN source_name='PANIC' THEN 'CRITICAL'
  WHEN source_name='REPORT' THEN upper(payload->>'severity')
  ELSE upper((payload->>'payload_json')::jsonb->>'severity') END;
 opened=NOT deleted AND CASE source_name
  WHEN 'PANIC' THEN payload->>'status' IN ('NEW','ACKNOWLEDGED') AND payload->>'resolved_at' IS NULL
  WHEN 'REPORT' THEN payload->>'report_type'='INCIDENT' AND upper(payload->>'severity') IN ('CRITICAL','HIGH')
   AND payload->>'status' NOT IN ('FINALIZED','CLOSED','RESOLVED','DISCARDED','DRAFT')
   AND coalesce(payload->>'routing_status','') NOT IN ('FINALIZED','CLOSED','RESOLVED')
  ELSE false END;
 -- payload_json is stored as text by the source table.
 IF source_name='NOTIFICATION' THEN
  opened=NOT deleted AND upper((payload->>'payload_json')::jsonb->>'severity') IN ('CRITICAL','HIGH')
    AND payload->>'status'='FINALIZED' AND payload->>'operational_report_id' IS NULL;
 END IF;
 SELECT * INTO prior FROM dashboard_critical_case_history WHERE instance_country_id=country AND source_type=source_name AND source_id=source ORDER BY recorded_at DESC,id DESC LIMIT 1;
 IF FOUND AND prior.company_id IS NOT DISTINCT FROM company AND prior.client_id IS NOT DISTINCT FROM client
  AND prior.is_open=coalesce(opened,false) AND prior.occurred_at=occurred
  AND prior.kind=category AND prior.severity IS NOT DISTINCT FROM sev THEN RETURN; END IF;
 INSERT INTO dashboard_critical_history_coverage VALUES(country,recorded) ON CONFLICT DO NOTHING;
 INSERT INTO dashboard_critical_case_history(instance_country_id,source_type,source_id,company_id,client_id,kind,is_open,occurred_at,recorded_at,severity)
 VALUES(country,source_name,source,company,client,category,coalesce(opened,false),occurred,recorded,sev);
END $$;

-- Estado actual: se vuelve a registrar cada punto con las reglas nuevas. Las versiones nuevas quedan con recorded_at de
-- hoy, así que los periodos cerrados anteriores a esta migración no cambian por el replay.
DO $$ DECLARE p record;
BEGIN
 FOR p IN SELECT id FROM point LOOP PERFORM sgi_refresh_dashboard_critical_point(p.id); END LOOP;
END $$;
