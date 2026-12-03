CREATE TABLE communication_official_action (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    chat_message_id uuid NOT NULL REFERENCES communication_chat_message(id),
    employee_id uuid NOT NULL,
    opened_at timestamptz,
    confirmed_at timestamptz,
    signed_at timestamptz,
    read_event_id uuid,
    signed_event_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_communication_official_action_message UNIQUE (chat_message_id)
);

CREATE INDEX ix_communication_official_action_employee
    ON communication_official_action (instance_country_id, employee_id, chat_message_id);
