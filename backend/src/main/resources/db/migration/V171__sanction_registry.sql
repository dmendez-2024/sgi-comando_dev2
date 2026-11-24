-- Registro único de sanciones (una fila por empleado sancionado).
-- Origen SUPERVISION: sanción del paso 6 de la Supervisión de Puesto (SGI Operador).
-- Origen INCIDENT: reservado para incidentes; el flujo de Consola aún usa incident_sanction_employee.
--
-- Estados:
--   PENDING_APPROVAL  Grave del supervisor, espera Coordinador/Asistente en Novedades.
--   APPROVED          Lista para enviar a SIC:DHO (Leve/Media directa, o Grave aprobada).
--   REJECTED          Grave rechazada en Novedades. No se envía a DHO.
--   REGISTERED        DHO confirmó el registro (callback).
--   IMPUGNED          El agente impugnó desde CM Conmigo (callback).
--   FIRM              Sanción firme: 72 h sin impugnación, impugnación rechazada o Grave.
--   ANNULLED          DHO aceptó la impugnación.
--
-- delivery_status sigue el envío a DHO por separado del estado de negocio.
CREATE TABLE sanction (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    origin_type varchar(20) NOT NULL,
    origin_id uuid NOT NULL,
    employee_id uuid NOT NULL,
    persona_id bigint,
    emitter_employee_id uuid,
    emitter_persona_id bigint,
    emitter_username varchar(160) NOT NULL,
    point_id uuid NOT NULL,
    post_id uuid,
    severity varchar(10) NOT NULL,
    description varchar(500) NOT NULL,
    occurred_at timestamptz NOT NULL,
    status varchar(20) NOT NULL,
    impugnable boolean NOT NULL,
    impugnation_due_at timestamptz,
    approved_by varchar(160),
    approved_by_role varchar(48),
    approved_by_persona_id bigint,
    approved_at timestamptz,
    review_comment varchar(1000),
    delivery_status varchar(20) NOT NULL DEFAULT 'NOT_REQUIRED',
    delivery_event_id uuid,
    delivery_attempts integer NOT NULL DEFAULT 0,
    delivery_next_attempt_at timestamptz,
    delivery_sent_at timestamptz,
    delivery_last_http_status integer,
    delivery_last_error varchar(500),
    dho_sanction_id bigint,
    dho_status_at timestamptz,
    dho_responsible varchar(160),
    dho_observation varchar(4000),
    last_event_id uuid,
    last_event_hash varchar(64),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT ck_sanction_origin CHECK (origin_type IN ('SUPERVISION','INCIDENT')),
    CONSTRAINT ck_sanction_severity CHECK (severity IN ('LOW','MEDIUM','HIGH')),
    CONSTRAINT ck_sanction_status CHECK (status IN
        ('PENDING_APPROVAL','APPROVED','REJECTED','REGISTERED','IMPUGNED','FIRM','ANNULLED')),
    CONSTRAINT ck_sanction_delivery_status CHECK (delivery_status IN ('NOT_REQUIRED','PENDING','SENT','FAILED')),
    CONSTRAINT ck_sanction_delivery_attempts CHECK (delivery_attempts >= 0),
    CONSTRAINT ck_sanction_impugnation CHECK (impugnable = (severity <> 'HIGH')),
    CONSTRAINT uq_sanction_origin_employee UNIQUE (instance_country_id, origin_type, origin_id, employee_id)
);

CREATE INDEX ix_sanction_status ON sanction(instance_country_id, status, created_at DESC);
CREATE INDEX ix_sanction_delivery_pending ON sanction(instance_country_id, delivery_next_attempt_at)
    WHERE delivery_status = 'PENDING';
CREATE UNIQUE INDEX ux_sanction_delivery_event ON sanction(delivery_event_id) WHERE delivery_event_id IS NOT NULL;
CREATE UNIQUE INDEX ux_sanction_dho_id ON sanction(instance_country_id, dho_sanction_id) WHERE dho_sanction_id IS NOT NULL;
CREATE UNIQUE INDEX ux_sanction_last_event ON sanction(last_event_id) WHERE last_event_id IS NOT NULL;

-- Trazabilidad de cada cambio de estado (Novedades, envío y avisos de DHO).
CREATE TABLE sanction_history (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    sanction_id uuid NOT NULL REFERENCES sanction(id) ON DELETE CASCADE,
    action varchar(24) NOT NULL,
    previous_status varchar(20),
    resulting_status varchar(20) NOT NULL,
    actor varchar(160) NOT NULL,
    actor_role varchar(48) NOT NULL,
    comment varchar(4000),
    created_at timestamptz NOT NULL
);
CREATE INDEX ix_sanction_history ON sanction_history(instance_country_id, sanction_id, created_at);

-- Sanciones ya registradas por supervisores antes de este cambio: quedan visibles en el
-- registro, pero sin envío a DHO (NOT_REQUIRED) para no disparar entregas retroactivas.
INSERT INTO sanction (id, instance_country_id, origin_type, origin_id, employee_id, emitter_employee_id,
                      emitter_username, point_id, post_id, severity, description, occurred_at, status,
                      impugnable, created_at, updated_at)
SELECT gen_random_uuid(), e.instance_country_id, 'SUPERVISION', e.id, e.agent_employee_id, e.supervisor_employee_id,
       e.created_by, e.point_id, e.post_id, e.sanction_severity, left(e.sanction_description, 500), e.captured_at,
       CASE WHEN e.sanction_severity = 'HIGH' THEN 'PENDING_APPROVAL' ELSE 'APPROVED' END,
       e.sanction_severity <> 'HIGH', e.created_at, e.created_at
FROM supervisor_evaluation e
WHERE e.sanction_applies AND e.sanction_severity IS NOT NULL AND e.sanction_description IS NOT NULL;
