-- Evidencia propia de la sanción en Notificar Incidente (Consola): hasta 3 imágenes en la sección
-- "Evidencia de la sanción (opcional)", guardadas como evidence_object con target_type INCIDENT_SANCTION.
-- Son las que se envían a DHO con la sanción (antes se tomaban las de la descripción del incidente).
ALTER TABLE evidence_object DROP CONSTRAINT ck_evidence_object_target_type;
ALTER TABLE evidence_object ADD CONSTRAINT ck_evidence_object_target_type CHECK
 (target_type IN ('PATROL_CHECKPOINT','CONSIGNMENT_EVIDENCE','LOGBOOK_FIELD','INVENTORY_ASSET',
 'SUPERVISOR_AGENT_PHOTO','POST_CONFIG','INCIDENT_DESCRIPTION','INCIDENT_RESOLUTION','CONSIGNMENT_REQUEST',
 'OPERATIONAL_REPORT','SUPERVISOR_SANCTION_IMAGE','INCIDENT_SANCTION'));
ALTER TABLE evidence_object DROP CONSTRAINT ck_evidence_object_context;
ALTER TABLE evidence_object ADD CONSTRAINT ck_evidence_object_context CHECK (
 (target_type IN ('INCIDENT_DESCRIPTION','INCIDENT_RESOLUTION','INCIDENT_SANCTION') AND incident_id IS NOT NULL
   AND incident_id=event_id AND incident_id=target_id AND assignment_id IS NULL AND employee_id IS NULL)
 OR (target_type NOT IN ('INCIDENT_DESCRIPTION','INCIDENT_RESOLUTION','INCIDENT_SANCTION') AND incident_id IS NULL
   AND assignment_id IS NOT NULL AND employee_id IS NOT NULL));
