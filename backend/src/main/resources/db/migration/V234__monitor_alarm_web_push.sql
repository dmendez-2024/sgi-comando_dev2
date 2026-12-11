-- Suscripciones de las estaciones de Monitoreo. El endpoint es una capacidad secreta;
-- la notificación push no incluye datos de la alarma ni del cliente.
CREATE TABLE monitor_alarm_push_subscription (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    persona_id bigint NOT NULL,
    endpoint text NOT NULL,
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT current_timestamp,
    updated_at timestamptz NOT NULL DEFAULT current_timestamp,
    UNIQUE(instance_country_id, endpoint)
);
CREATE INDEX ix_monitor_alarm_push_subscription_persona
    ON monitor_alarm_push_subscription(instance_country_id, persona_id, expires_at);

-- Se crea en la misma transacción de la alarma: sobrevive a reinicios y evita duplicados.
CREATE TABLE monitor_alarm_push_delivery (
    alarm_id uuid NOT NULL REFERENCES operator_panic_alarm(id) ON DELETE CASCADE,
    subscription_id uuid NOT NULL REFERENCES monitor_alarm_push_subscription(id) ON DELETE CASCADE,
    state varchar(16) NOT NULL DEFAULT 'PENDING',
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT current_timestamp,
    delivered_at timestamptz,
    PRIMARY KEY(alarm_id, subscription_id)
);
CREATE INDEX ix_monitor_alarm_push_delivery_pending
    ON monitor_alarm_push_delivery(next_attempt_at) WHERE state='PENDING';
