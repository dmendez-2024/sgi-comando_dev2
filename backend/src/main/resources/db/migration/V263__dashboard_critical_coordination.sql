-- Incidentes críticos abiertos (dashboard): la falta de un supervisor o de un monitor no queda abierta para siempre.
-- Un incidente de un Puesto de Coordinación se resuelve en la Consola y no crea una novedad (no hay Punto de cliente). Al
-- finalizarlo no queda nada pendiente; con la regla de V262 seguiría contando como crítico abierto, sin ningún paso que lo cierre.
-- Misma función de V262; solo cambia esa condición. No hay datos que corregir: esos incidentes no existían antes de esta versión.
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
  WHEN source_name='REPORT' AND payload->>'report_type'<>'INCIDENT' THEN 'OTHER'
  WHEN source_name IN ('REPORT','NOTIFICATION') AND payload->>'status'='DRAFT' THEN 'OTHER'
  ELSE 'INCIDENT' END;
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
    AND payload->>'status'='FINALIZED' AND payload->>'operational_report_id' IS NULL
    AND coalesce((payload->>'payload_json')::jsonb->>'coordinationPostId','')='';
 END IF;
 SELECT * INTO prior FROM dashboard_critical_case_history WHERE instance_country_id=country AND source_type=source_name AND source_id=source ORDER BY recorded_at DESC,id DESC LIMIT 1;
 IF FOUND AND prior.company_id IS NOT DISTINCT FROM company AND prior.client_id IS NOT DISTINCT FROM client
  AND prior.is_open=coalesce(opened,false) AND prior.occurred_at=occurred
  AND prior.kind=category AND prior.severity IS NOT DISTINCT FROM sev THEN RETURN; END IF;
 INSERT INTO dashboard_critical_history_coverage VALUES(country,recorded) ON CONFLICT DO NOTHING;
 INSERT INTO dashboard_critical_case_history(instance_country_id,source_type,source_id,company_id,client_id,kind,is_open,occurred_at,recorded_at,severity)
 VALUES(country,source_name,source,company,client,category,coalesce(opened,false),occurred,recorded,sev);
END $$;
