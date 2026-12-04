-- Registro desde esta migración: el alcance vigente no permite reconstruir
-- de forma fiable los puestos que estuvieron activos en el pasado.
CREATE TABLE patrol_protocol_history_capture (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    started_at timestamptz NOT NULL
);
INSERT INTO patrol_protocol_history_capture(singleton, started_at)
VALUES (true, transaction_timestamp());

CREATE TABLE patrol_protocol_history (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    protocol_id uuid NOT NULL,
    post_id uuid,
    event_type varchar(20) NOT NULL CHECK (event_type IN ('BASELINE', 'STATUS', 'SCOPE_ADDED', 'SCOPE_REMOVED')),
    status varchar(24),
    occurred_at timestamptz NOT NULL DEFAULT statement_timestamp()
);

CREATE INDEX ix_patrol_protocol_history_lookup
    ON patrol_protocol_history(instance_country_id, protocol_id, occurred_at, id);

-- La línea base representa solo el estado observado en el momento de la migración.
INSERT INTO patrol_protocol_history(instance_country_id, protocol_id, post_id, event_type, status, occurred_at)
SELECT p.instance_country_id, p.id, NULL, 'BASELINE', p.status, transaction_timestamp() FROM patrol_protocol p;
INSERT INTO patrol_protocol_history(instance_country_id, protocol_id, post_id, event_type, status, occurred_at)
SELECT s.instance_country_id, s.protocol_id, s.post_id, 'SCOPE_ADDED', p.status, transaction_timestamp()
FROM patrol_protocol_post_scope s JOIN patrol_protocol p
  ON p.id=s.protocol_id AND p.instance_country_id=s.instance_country_id;

CREATE INDEX ix_patrol_protocol_history_scope
    ON patrol_protocol_history(instance_country_id, protocol_id, post_id, occurred_at DESC, id DESC);

CREATE FUNCTION record_patrol_protocol_status() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status THEN
        INSERT INTO patrol_protocol_history(instance_country_id, protocol_id, event_type, status)
        VALUES (NEW.instance_country_id, NEW.id, 'STATUS', NEW.status);
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_patrol_protocol_status_history
AFTER INSERT OR UPDATE OF status ON patrol_protocol
FOR EACH ROW EXECUTE FUNCTION record_patrol_protocol_status();

CREATE FUNCTION record_patrol_protocol_scope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        INSERT INTO patrol_protocol_history(instance_country_id, protocol_id, post_id, event_type)
        VALUES (NEW.instance_country_id, NEW.protocol_id, NEW.post_id, 'SCOPE_ADDED');
        RETURN NEW;
    END IF;
    INSERT INTO patrol_protocol_history(instance_country_id, protocol_id, post_id, event_type)
    VALUES (OLD.instance_country_id, OLD.protocol_id, OLD.post_id, 'SCOPE_REMOVED');
    RETURN OLD;
END $$;
CREATE TRIGGER trg_patrol_protocol_scope_history
AFTER INSERT OR DELETE ON patrol_protocol_post_scope
FOR EACH ROW EXECUTE FUNCTION record_patrol_protocol_scope();
