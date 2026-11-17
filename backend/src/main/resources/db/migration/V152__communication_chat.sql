-- Comunicación con agentes (SGI: Comando -> SGI: Operador). Ver docs/PLAN_COMUNICACION_AGENTES.md.
-- Envíos desde la web (bidireccional o unidireccional anónimo), conversaciones 1 a 1 usuario de Comando <-> agente o
-- supervisor, línea de tiempo con cola de entrega por destinatario y adjuntos guardados en MinIO.

-- 1) Sala "Cajamarca": recibe los mensajes unidireccionales (anónimos). Convive con "Monitor Consola" (OBSINT), que
--    sigue siendo la sala por defecto (is_default). sort_order fija el orden en SGI Operador: Cajamarca primero.
ALTER TABLE communication_room DROP CONSTRAINT IF EXISTS communication_room_source_check;
ALTER TABLE communication_room ADD CONSTRAINT communication_room_source_check
    CHECK (source IN ('OBSINT_CONSOLE', 'COMANDO_BROADCAST'));
ALTER TABLE communication_room ADD COLUMN sort_order int NOT NULL DEFAULT 100;
UPDATE communication_room SET sort_order = 10 WHERE code = 'MONITOR_CONSOLA';

INSERT INTO communication_room(id, instance_country_id, code, name, source, is_default, active, sort_order, created_at, updated_at)
SELECT gen_random_uuid(), c.instance_country_id, 'COMANDO_DIFUSION', 'Cajamarca', 'COMANDO_BROADCAST', false, true, 0, now(), now()
  FROM instance_country_context c
 WHERE c.singleton_key = 1
ON CONFLICT (instance_country_id, code) DO NOTHING;

-- Cursor de sincronización de SGI Operador (0041): cambia en cada alta o modificación de mensajes y conversaciones.
CREATE SEQUENCE communication_change_seq;

CREATE FUNCTION communication_touch_change_seq() RETURNS trigger AS $$
BEGIN
    NEW.change_seq := nextval('communication_change_seq');
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- 2) Envío: una fila por cada "Enviar" en la web.
CREATE TABLE communication_message (
    id                  uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    company_id          uuid NOT NULL,
    mode                varchar(10) NOT NULL CHECK (mode IN ('ONE_WAY', 'TWO_WAY')),
    target              varchar(12) NOT NULL CHECK (target IN ('ALL', 'FILTER', 'AGENTS', 'CONVERSATION')),
    filter_client_id    uuid,
    filter_point_id     uuid,
    filter_post_id      uuid,
    text                varchar(500),
    sender_username     varchar(254) NOT NULL,
    sender_persona_id   bigint,
    sender_name         varchar(200),
    sender_role         varchar(120),
    client_request_id   uuid NOT NULL,
    recipients_total    int NOT NULL DEFAULT 0,
    delivery_status     varchar(20) NOT NULL,
    sent_at             timestamptz NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT uq_communication_message_request UNIQUE (instance_country_id, sender_username, client_request_id)
);
CREATE INDEX ix_communication_message_sender ON communication_message(instance_country_id, sender_username, sent_at);

-- 3) Conversación 1 a 1: un usuario de Comando (dueño) y un empleado (agente o supervisor).
CREATE TABLE communication_conversation (
    id                    uuid PRIMARY KEY,
    instance_country_id   uuid NOT NULL,
    company_id            uuid NOT NULL,
    owner_username        varchar(254) NOT NULL,
    owner_persona_id      bigint,
    owner_name            varchar(200),
    owner_role            varchar(120),
    employee_id           uuid NOT NULL,
    agent_persona_id      bigint,
    agent_name            varchar(200),
    agent_role            varchar(120),
    client_id             uuid,
    point_id              uuid,
    point_name            varchar(200),
    post_id               uuid,
    post_name             varchar(200),
    coordination_post_name varchar(200),
    agent_visible         boolean NOT NULL DEFAULT false,
    status                varchar(10) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CLOSED')),
    last_message_at       timestamptz,
    last_message_preview  varchar(160),
    last_message_kind     varchar(10),
    last_message_direction varchar(3),
    owner_unread          int NOT NULL DEFAULT 0,
    agent_unread          int NOT NULL DEFAULT 0,
    change_seq            bigint NOT NULL,
    created_at            timestamptz NOT NULL,
    updated_at            timestamptz NOT NULL,
    CONSTRAINT uq_communication_conversation UNIQUE (instance_country_id, owner_username, employee_id)
);
CREATE INDEX ix_communication_conversation_owner ON communication_conversation(instance_country_id, owner_username, last_message_at DESC);
CREATE INDEX ix_communication_conversation_agent ON communication_conversation(instance_country_id, employee_id, change_seq) WHERE agent_visible;
CREATE TRIGGER trg_communication_conversation_seq BEFORE INSERT OR UPDATE ON communication_conversation
    FOR EACH ROW EXECUTE FUNCTION communication_touch_change_seq();

-- 4) Línea de tiempo y cola de entrega: una fila por destinatario (OUT) o por respuesta del agente (IN).
--    ONE_WAY: visible_to_agent=false (el agente lo ve en la sala Cajamarca por room_id, nunca en el 1 a 1).
CREATE TABLE communication_chat_message (
    id                  uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    conversation_id     uuid NOT NULL REFERENCES communication_conversation(id),
    message_id          uuid REFERENCES communication_message(id),
    room_id             uuid REFERENCES communication_room(id),
    direction           varchar(3)  NOT NULL CHECK (direction IN ('OUT', 'IN')),
    kind                varchar(10) NOT NULL CHECK (kind IN ('ONE_WAY', 'TWO_WAY', 'REPLY')),
    visible_to_agent    boolean NOT NULL,
    text                varchar(500),
    client_message_id   uuid,
    employee_id         uuid NOT NULL,
    persona_id          bigint,
    assignment_id       uuid,
    company_id          uuid NOT NULL,
    client_id           uuid,
    point_id            uuid,
    post_id             uuid,
    point_name          varchar(200),
    post_name           varchar(200),
    shift_status        varchar(15),
    status              varchar(20) NOT NULL CHECK (status IN ('PENDING', 'SENT', 'DELIVERED', 'READ', 'FAILED')),
    attempts            int NOT NULL DEFAULT 0,
    next_attempt_at     timestamptz,
    last_error          varchar(200),
    local_recipients    int,
    sent_at             timestamptz NOT NULL,
    delivered_at        timestamptz,
    delivered_via       varchar(20),
    read_at             timestamptz,
    read_via            varchar(20),
    push_sent_at        timestamptz,
    push_error          varchar(120),
    read_by_owner_at    timestamptz,
    change_seq          bigint NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    CONSTRAINT uq_communication_reply UNIQUE (conversation_id, client_message_id)
);
CREATE INDEX ix_ccm_dispatch     ON communication_chat_message(next_attempt_at) WHERE status = 'PENDING' AND direction = 'OUT' AND next_attempt_at IS NOT NULL;
CREATE INDEX ix_ccm_conversation ON communication_chat_message(conversation_id, sent_at);
CREATE INDEX ix_ccm_message      ON communication_chat_message(message_id);
CREATE INDEX ix_ccm_agent_sync   ON communication_chat_message(instance_country_id, employee_id, change_seq);
CREATE INDEX ix_ccm_room         ON communication_chat_message(room_id, employee_id, sent_at) WHERE room_id IS NOT NULL;
CREATE INDEX ix_ccm_kpis         ON communication_chat_message(instance_country_id, company_id, sent_at);
CREATE INDEX ix_ccm_unread_owner ON communication_chat_message(conversation_id) WHERE direction = 'IN' AND read_by_owner_at IS NULL;
CREATE TRIGGER trg_communication_chat_message_seq BEFORE INSERT OR UPDATE ON communication_chat_message
    FOR EACH ROW EXECUTE FUNCTION communication_touch_change_seq();

-- 5) Adjuntos: el binario vive en MinIO (bucket sgi.storage.communication-bucket); aquí solo la referencia.
CREATE TABLE communication_attachment (
    id                   uuid PRIMARY KEY,
    instance_country_id  uuid NOT NULL,
    client_attachment_id uuid NOT NULL,
    uploaded_by          varchar(254) NOT NULL,
    uploader_side        varchar(10) NOT NULL CHECK (uploader_side IN ('COMANDO', 'OPERATOR')),
    message_id           uuid REFERENCES communication_message(id),
    chat_message_id      uuid REFERENCES communication_chat_message(id),
    kind                 varchar(10) NOT NULL CHECK (kind IN ('IMAGE', 'FILE')),
    original_name        varchar(200) NOT NULL,
    content_type         varchar(100) NOT NULL,
    size_bytes           bigint NOT NULL,
    sha256               char(64) NOT NULL,
    bucket               varchar(63) NOT NULL,
    object_key           varchar(300) NOT NULL,
    status               varchar(10) NOT NULL DEFAULT 'UPLOADED' CHECK (status IN ('UPLOADED', 'LINKED')),
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,
    CONSTRAINT uq_communication_attachment_client UNIQUE (instance_country_id, uploaded_by, client_attachment_id)
);
CREATE INDEX ix_communication_attachment_message ON communication_attachment(message_id);
CREATE INDEX ix_communication_attachment_chat    ON communication_attachment(chat_message_id);
CREATE INDEX ix_communication_attachment_orphan  ON communication_attachment(created_at) WHERE status = 'UPLOADED';
