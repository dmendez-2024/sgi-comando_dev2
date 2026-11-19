-- Estado de lectura individual para las alertas operativas de la campana.
-- La lectura no modifica el estado del caso ni su visibilidad en los módulos.
CREATE TABLE operational_notification_read (
  instance_country_id uuid NOT NULL,
  username varchar(255) NOT NULL,
  notification_id varchar(120) NOT NULL,
  read_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_operational_notification_read
    PRIMARY KEY (instance_country_id, username, notification_id)
);

CREATE INDEX ix_operational_notification_read_user
  ON operational_notification_read(instance_country_id, username, read_at DESC);
