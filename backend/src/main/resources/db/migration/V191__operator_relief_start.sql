-- Relevo en dos hitos (inicio y fin), como Patrullas. SGI Operador envía RELIEF_STARTED al abrir el relevo y el
-- RELIEF_SUBMITTED de siempre al confirmarlo. Solo agrega una tabla y redefine la vista de la bandeja de Consignas:
-- no modifica tablas ni datos existentes.
-- Se numeró V190 en desarrollo local (V190 es logbook_vehicle_identity en sgiComandoDev): IF NOT EXISTS permite
-- aplicarla sin error donde la tabla ya se creó con ese número.

-- Un inicio por asignación (tenant, assignment_id): los reintentos y otros eventId de la misma asignación no crean otro.
-- El relevo completo NO exige un inicio previo (apps anteriores no lo envían); inicio y fin se enlazan por asignación.
CREATE TABLE IF NOT EXISTS operator_relief_start (
 id uuid PRIMARY KEY,
 instance_country_id uuid NOT NULL,
 assignment_id uuid NOT NULL REFERENCES operational_assignment(id),
 post_id uuid,
 coordination_post_id uuid,
 shift_occurrence_id uuid NOT NULL,
 employee_id uuid NOT NULL,
 username varchar(160) NOT NULL,
 device_id varchar(120) NOT NULL,
 batch_id uuid NOT NULL,
 correlation_id uuid NOT NULL,
 expected_outgoing_employee_id uuid,
 started_at timestamptz NOT NULL,
 received_at timestamptz NOT NULL DEFAULT current_timestamp,
 latitude double precision,
 longitude double precision,
 accuracy_m double precision,
 payload_json text NOT NULL,
 CONSTRAINT uq_operator_relief_start_assignment UNIQUE (instance_country_id, assignment_id),
 CONSTRAINT ck_operator_relief_start_target CHECK ((post_id IS NULL) <> (coordination_post_id IS NULL))
);
CREATE INDEX IF NOT EXISTS ix_operator_relief_start_time ON operator_relief_start(instance_country_id, started_at DESC, id);

-- Bandeja de Consignas: un relevo iniciado sin relevo completo aparece "En curso" (IN_PROGRESS) con la hora de inicio;
-- el relevo completo conserva su fila (COMPLETED), toma como fecha la del inicio si lo hubo e informa startedAt.
-- Mismas columnas y en el mismo orden que V187. ConsignmentExecutionResource.INDEX_SQL replica estas filas.
CREATE OR REPLACE VIEW consignment_execution_inbox AS
SELECT 'opr-review-' || r.id::text AS id, r.instance_country_id,
 pt.company_id, po.id AS post_id, 'REVIEW'::text AS source, 'ADHOC'::text AS type,
 'OPR-' || upper(left(r.id::text,8)) AS code, r.title AS name, r.submitted_at AS started_at, 'PENDING'::text AS status,
 coalesce(nullif(pt.client_name,''),'—') AS client, coalesce(nullif(c.name,''),'—') AS company,
 coalesce(nullif(pt.city,''),'—') AS city, coalesce(nullif(pt.name,''),'—') AS point,
 coalesce(nullif(po.name,''),'—') AS post, r.username AS responsible,
 (jsonb_build_object('id',r.id,'title',r.title,'instruction',r.instruction,'priority',r.priority,
 'submittedAt',r.submitted_at,'schedule',r.schedule,'startTime',r.start_time,'endTime',r.end_time,
 'status',r.status,'submittedBy',r.username,'hasPhoto',r.has_photo,'pointId',r.point_id,'postId',r.post_id,'scope',r.scope)) || jsonb_build_object('clientName',pt.client_name,'companyName',c.name,'companyCode',c.code,
 'city',pt.city,'pointName',pt.name,'postName',po.name) AS data
 FROM operator_consignment_review_request r
 JOIN post po ON po.id=r.post_id AND po.instance_country_id=r.instance_country_id
 JOIN point pt ON pt.id=r.point_id AND pt.instance_country_id=r.instance_country_id
 LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=r.instance_country_id
 WHERE r.status='PENDING'
UNION ALL
SELECT 'protocol-compliance-' || cc.id::text AS id, cc.instance_country_id,
 pt.company_id, po.id AS post_id, 'COMPLIANCE'::text AS source, 'ADHOC'::text AS type,
 cs.code AS code, cs.title AS name, coalesce(cc.executed_at,cc.confirmed_at) AS started_at, 'COMPLETED'::text AS status,
 coalesce(nullif(pt.client_name,''),'—') AS client, coalesce(nullif(c.name,''),'—') AS company,
 coalesce(nullif(pt.city,''),'—') AS city, coalesce(nullif(pt.name,''),'—') AS point,
 coalesce(nullif(po.name,''),'—') AS post, coalesce(e.full_name,cc.username,'Operador') AS responsible,
 (jsonb_build_object('id',cc.id,'code',cs.code,'title',cs.title,'instruction',cs.instruction,'priority',cs.priority,
 'protocolCode',cp.code,'protocolName',cp.name,'responsible',coalesce(e.full_name,cc.username),'username',cc.username,
 'executedAt',coalesce(cc.executed_at,cc.confirmed_at),'confirmedAt',cc.confirmed_at,'comment',cc.comment,'photoCount',cc.photo_count)) || jsonb_build_object('clientName',pt.client_name,'companyName',c.name,'companyCode',c.code,
 'city',pt.city,'pointName',pt.name,'postName',po.name) AS data
 FROM consignment_compliance cc
 JOIN consignment cs ON cs.id=cc.consignment_id AND cs.instance_country_id=cc.instance_country_id
 JOIN consignment_protocol cp ON cp.id=cc.protocol_id AND cp.instance_country_id=cc.instance_country_id
 JOIN operational_assignment a ON a.id=cc.assignment_id AND a.instance_country_id=cc.instance_country_id
 JOIN shift_occurrence sh ON sh.id=a.shift_occurrence_id AND sh.instance_country_id=a.instance_country_id
 JOIN post po ON po.id=sh.post_id AND po.instance_country_id=sh.instance_country_id
 JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=po.instance_country_id
 LEFT JOIN employee_operational_snapshot e ON e.employee_id=cc.employee_id AND e.instance_country_id=cc.instance_country_id
 LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=cc.instance_country_id
 WHERE cc.result='CUMPLIDA'
UNION ALL
SELECT 'relief-' || s.id::text AS id, s.instance_country_id,
 pt.company_id, po.id AS post_id, 'RELIEF'::text AS source, 'RELIEF'::text AS type,
 'REL-' || upper(left(s.id::text,8)) AS code, 'Relevo de puesto'::text AS name, coalesce(st.started_at,r.executed_at,s.received_at) AS started_at, 'COMPLETED'::text AS status,
 coalesce(nullif(pt.client_name,''),'—') AS client, coalesce(nullif(c.name,''),'—') AS company,
 coalesce(nullif(pt.city,''),'—') AS city, coalesce(nullif(pt.name,''),'—') AS point,
 coalesce(nullif(po.name,''),'—') AS post, coalesce(nullif(s.context_json::jsonb->>'incomingEmployeeName',''),e.full_name,s.username,'Operador') AS responsible,
 (jsonb_build_object('reliefId',s.id,'receivedAt',s.received_at,'startedAt',st.started_at,'submittedBy',coalesce(e.full_name,s.username),
 'incomingEmployeeName',s.context_json::jsonb->>'incomingEmployeeName','inventoryStatus',coalesce(r.inventory_result,'PENDING_SOURCE'),
 'photoCount',(SELECT count(*) FROM operator_relief_evidence ev WHERE ev.instance_country_id=s.instance_country_id AND ev.event_id=s.id),
 'event',jsonb_build_object('executedAt',coalesce(r.executed_at,s.received_at),'unilateral',r.unilateral,'reliefMode',r.relief_mode))) || jsonb_build_object('clientName',pt.client_name,'companyName',c.name,'companyCode',c.code,
 'city',pt.city,'pointName',pt.name,'postName',po.name) AS data
 FROM operator_relief_submission s
 JOIN relief_event r ON r.id=s.id AND r.instance_country_id=s.instance_country_id
 JOIN post po ON po.id=r.post_id AND po.instance_country_id=s.instance_country_id
 JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=s.instance_country_id
 LEFT JOIN employee_operational_snapshot e ON e.employee_id=s.employee_id AND e.instance_country_id=s.instance_country_id
 LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=s.instance_country_id
 LEFT JOIN operator_relief_start st ON st.instance_country_id=s.instance_country_id AND st.assignment_id=s.assignment_id
 WHERE true
UNION ALL
SELECT 'relief-' || st.id::text AS id, st.instance_country_id,
 pt.company_id, po.id AS post_id, 'RELIEF'::text AS source, 'RELIEF'::text AS type,
 'REL-' || upper(left(st.id::text,8)) AS code, 'Relevo de puesto'::text AS name, st.started_at AS started_at, 'IN_PROGRESS'::text AS status,
 coalesce(nullif(pt.client_name,''),'—') AS client, coalesce(nullif(c.name,''),'—') AS company,
 coalesce(nullif(pt.city,''),'—') AS city, coalesce(nullif(pt.name,''),'—') AS point,
 coalesce(nullif(po.name,''),'—') AS post, coalesce(e.full_name,st.username,'Operador') AS responsible,
 (jsonb_build_object('reliefId',st.id,'receivedAt',NULL,'startedAt',st.started_at,'submittedBy',coalesce(e.full_name,st.username),
 'incomingEmployeeName',e.full_name,'inventoryStatus',NULL,'photoCount',0,'status','IN_PROGRESS')) || jsonb_build_object('clientName',pt.client_name,'companyName',c.name,'companyCode',c.code,
 'city',pt.city,'pointName',pt.name,'postName',po.name) AS data
 FROM operator_relief_start st
 JOIN post po ON po.id=st.post_id AND po.instance_country_id=st.instance_country_id
 JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=st.instance_country_id
 LEFT JOIN employee_operational_snapshot e ON e.employee_id=st.employee_id AND e.instance_country_id=st.instance_country_id
 LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=st.instance_country_id
 WHERE NOT EXISTS (SELECT 1 FROM operator_relief_submission s WHERE s.instance_country_id=st.instance_country_id AND s.assignment_id=st.assignment_id)
UNION ALL
SELECT 'post-closure-' || cl.id::text AS id, cl.instance_country_id,
 pt.company_id, po.id AS post_id, 'CLOSURE'::text AS source, 'RELIEF'::text AS type,
 'REL-' || upper(left(cl.id::text,8)) AS code, 'Cierre de puesto'::text AS name, cl.confirmed_at AS started_at, 'COMPLETED'::text AS status,
 coalesce(nullif(pt.client_name,''),'—') AS client, coalesce(nullif(c.name,''),'—') AS company,
 coalesce(nullif(pt.city,''),'—') AS city, coalesce(nullif(pt.name,''),'—') AS point,
 coalesce(nullif(po.name,''),'—') AS post, coalesce(e.full_name,'Agente de seguridad') AS responsible,
 (jsonb_build_object('id',cl.id,'confirmedAt',cl.confirmed_at,'scheduledEndAt',cl.scheduled_end_at,
 'inventoryNotes',cl.inventory_notes,'postCondition',cl.post_condition,'consignmentsNotes',cl.consignments_notes,
 'noveltiesNotes',cl.novelties_notes,'observations',cl.observations,'employeeName',coalesce(e.full_name,'Agente de seguridad'))) || jsonb_build_object('clientName',pt.client_name,'companyName',c.name,'companyCode',c.code,
 'city',pt.city,'pointName',pt.name,'postName',po.name) AS data
 FROM operator_post_closure cl
 JOIN post po ON po.id=cl.post_id AND po.instance_country_id=cl.instance_country_id
 JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=cl.instance_country_id
 LEFT JOIN employee_operational_snapshot e ON e.employee_id=cl.employee_id AND e.instance_country_id=cl.instance_country_id
 LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=cl.instance_country_id
 WHERE true
UNION ALL
SELECT 'patrol-execution-' || pe.id::text AS id, pe.instance_country_id,
 pt.company_id, po.id AS post_id, 'PATROL'::text AS source, 'PATROL'::text AS type,
 d.code AS code, d.name AS name, pe.started_at AS started_at, CASE coalesce(pe.result,'EN_CURSO') WHEN 'COMPLETA' THEN 'COMPLETED' WHEN 'EN_CURSO' THEN 'IN_PROGRESS' ELSE 'PENDING' END AS status,
 coalesce(nullif(pt.client_name,''),'—') AS client, coalesce(nullif(c.name,''),'—') AS company,
 coalesce(nullif(pt.city,''),'—') AS city, coalesce(nullif(pt.name,''),'—') AS point,
 coalesce(nullif(po.name,''),'—') AS post, coalesce(e.full_name,'Operador') AS responsible,
 (jsonb_build_object('id',pe.id,'patrolCode',d.code,'patrolName',d.name,'protocolCode',pr.code,'protocolName',pr.name,
 'startedAt',pe.started_at,'finishedAt',pe.finished_at,'result',coalesce(pe.result,'EN_CURSO'),'submittedBy',coalesce(e.full_name,'Operador'),
 'completedCheckpoints',(SELECT count(*) FROM (
   SELECT pce.checkpoint_id FROM patrol_checkpoint_execution pce WHERE pce.instance_country_id=pe.instance_country_id AND pce.patrol_execution_id=pe.id
   UNION SELECT te.target_id FROM task_execution te WHERE te.instance_country_id=pe.instance_country_id AND te.patrol_execution_id=pe.id AND te.target_type='PATROL_CHECKPOINT' AND te.status='RECEIVED') recorded),
 'totalCheckpoints',(SELECT count(*) FROM patrol_checkpoint pc WHERE pc.instance_country_id=pe.instance_country_id AND pc.patrol_definition_id=d.id),
 'checkpointEvents',coalesce((SELECT jsonb_agg(jsonb_build_object('name',pc.name,'result',events.result,'validatedAt',events.at) ORDER BY pc.sequence_no,events.at) FROM (
   SELECT pce.checkpoint_id,pce.result,pce.validated_at AS at FROM patrol_checkpoint_execution pce WHERE pce.instance_country_id=pe.instance_country_id AND pce.patrol_execution_id=pe.id
   UNION ALL SELECT te.target_id,'RECEIVED',te.executed_at FROM task_execution te WHERE te.instance_country_id=pe.instance_country_id AND te.patrol_execution_id=pe.id AND te.target_type='PATROL_CHECKPOINT' AND te.status='RECEIVED'
 ) events JOIN patrol_checkpoint pc ON pc.id=events.checkpoint_id AND pc.instance_country_id=pe.instance_country_id),'[]'::jsonb))) || jsonb_build_object('clientName',pt.client_name,'companyName',c.name,'companyCode',c.code,
 'city',pt.city,'pointName',pt.name,'postName',po.name) AS data
 FROM patrol_execution pe
 JOIN patrol_plan pl ON pl.id=pe.patrol_plan_id AND pl.instance_country_id=pe.instance_country_id
 JOIN patrol_definition d ON d.id=pl.patrol_definition_id AND d.instance_country_id=pe.instance_country_id
 JOIN patrol_protocol pr ON pr.id=d.protocol_id AND pr.instance_country_id=pe.instance_country_id
 JOIN post po ON po.id=pl.post_id AND po.instance_country_id=pe.instance_country_id
 JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=pe.instance_country_id
 LEFT JOIN employee_operational_snapshot e ON e.employee_id=pe.employee_id AND e.instance_country_id=pe.instance_country_id
 LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=pe.instance_country_id
 WHERE true;
