-- Mi Ruta del Escolta Lider. Las rutas son propias del empleado e Instancia PE.
CREATE TABLE escort_route (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    owner_employee_id uuid NOT NULL,
    name varchar(120) NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('DRAFT','READY')),
    revision integer NOT NULL CHECK (revision > 0),
    payload_hash varchar(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_escort_route_owner_page ON escort_route(instance_country_id,owner_employee_id,updated_at DESC,id DESC);

CREATE TABLE escort_route_point (
    route_id uuid NOT NULL REFERENCES escort_route(id) ON DELETE CASCADE,
    id uuid NOT NULL,
    kind varchar(16) NOT NULL CHECK (kind IN ('START','WAYPOINT','FINISH')),
    point_order smallint NOT NULL CHECK (point_order BETWEEN 0 AND 16),
    name varchar(120) NOT NULL,
    description varchar(200) NOT NULL DEFAULT '',
    latitude numeric(10,7) NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude numeric(10,7) NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    photo_bucket varchar(120),
    photo_key varchar(500),
    photo_content_type varchar(40),
    photo_sha256 varchar(64),
    PRIMARY KEY(route_id,id),
    UNIQUE(route_id,point_order)
);

CREATE TABLE escort_route_run (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    route_id uuid NOT NULL REFERENCES escort_route(id),
    employee_id uuid NOT NULL,
    assignment_id uuid NOT NULL REFERENCES operational_assignment(id),
    route_revision integer NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE','FINISHED')),
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    received_at timestamptz NOT NULL DEFAULT now(),
    finished_received_at timestamptz,
    CHECK ((status='ACTIVE' AND finished_at IS NULL) OR (status='FINISHED' AND finished_at IS NOT NULL))
);
CREATE UNIQUE INDEX ux_escort_active_run_per_employee ON escort_route_run(instance_country_id,employee_id) WHERE status='ACTIVE';
CREATE INDEX ix_escort_run_route ON escort_route_run(instance_country_id,route_id,started_at DESC);

CREATE TABLE escort_route_position (
    run_id uuid NOT NULL REFERENCES escort_route_run(id),
    sample_id uuid NOT NULL,
    captured_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    latitude numeric(10,7) NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude numeric(10,7) NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    accuracy_meters numeric(10,2) NOT NULL CHECK (accuracy_meters >= 0 AND accuracy_meters <= 10000),
    PRIMARY KEY(run_id,sample_id)
);
CREATE INDEX ix_escort_position_run_time ON escort_route_position(run_id,captured_at);
