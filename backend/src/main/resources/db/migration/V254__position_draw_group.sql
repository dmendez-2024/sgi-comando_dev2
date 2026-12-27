-- Sorteo de puestos por grupo (CMD-12): un grupo con nombre reúne puestos de uno o varios puntos del mismo cliente y Compañía.
-- Las tablas por punto (V209/V214) quedan como respaldo de solo lectura; el sistema deja de escribir en ellas.
CREATE TABLE position_draw_group (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    client_id uuid NOT NULL,
    company_id uuid NOT NULL,
    name varchar(120) NOT NULL,
    enabled boolean NOT NULL DEFAULT false,
    enabled_at timestamptz,
    -- Último cambio de puestos o activación: solo se sortean días cuyo primer turno empieza después.
    effective_after timestamptz,
    version integer NOT NULL DEFAULT 1,
    legacy_point_id uuid,
    created_by varchar(255) NOT NULL,
    updated_by varchar(255) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (instance_country_id, legacy_point_id)
);
CREATE INDEX ix_position_draw_group_enabled ON position_draw_group(instance_country_id) WHERE enabled;

-- Un puesto pertenece a un solo grupo, esté activo o inactivo: el UNIQUE no depende del estado del grupo.
CREATE TABLE position_draw_group_post (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    group_id uuid NOT NULL REFERENCES position_draw_group(id),
    post_id uuid NOT NULL REFERENCES post(id),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT ux_position_draw_group_post UNIQUE (instance_country_id, post_id)
);
CREATE INDEX ix_position_draw_group_post_group ON position_draw_group_post(instance_country_id, group_id);

CREATE TABLE position_draw_group_history (
    id uuid PRIMARY KEY,
    instance_country_id uuid NOT NULL,
    group_id uuid NOT NULL REFERENCES position_draw_group(id),
    action varchar(16) NOT NULL CHECK (action IN ('CREATED','UPDATED','ENABLED','DISABLED','MIGRATED')),
    reason text,
    version_before integer,
    version_after integer,
    enabled_before boolean,
    enabled_after boolean NOT NULL,
    name_before varchar(120),
    name_after varchar(120) NOT NULL,
    added_posts text,
    removed_posts text,
    post_count integer NOT NULL DEFAULT 0,
    changed_by varchar(255) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE INDEX ix_position_draw_group_history_group ON position_draw_group_history(instance_country_id, group_id, created_at DESC);

-- Resultado: uno por grupo y día. point_id queda solo cuando todos los puestos del grupo son del mismo punto.
ALTER TABLE shift_draw ADD COLUMN draw_group_id uuid REFERENCES position_draw_group(id);
ALTER TABLE shift_draw ADD COLUMN group_name varchar(120);
ALTER TABLE shift_draw ADD COLUMN membership_json text;
ALTER TABLE shift_draw ALTER COLUMN point_id DROP NOT NULL;
-- El punto de origen y destino se guarda con el resultado: no depende de cambios posteriores del puesto.
ALTER TABLE shift_draw_entry ADD COLUMN from_point_id uuid;
ALTER TABLE shift_draw_entry ADD COLUMN to_point_id uuid;
UPDATE shift_draw_entry e SET from_point_id=d.point_id, to_point_id=d.point_id FROM shift_draw d WHERE d.id=e.draw_id;
ALTER TABLE shift_draw_entry ALTER COLUMN from_point_id SET NOT NULL;
ALTER TABLE shift_draw_entry ALTER COLUMN to_point_id SET NOT NULL;

-- Cada configuración por punto pasa a un grupo local con sus mismos puestos, estado, fecha de activación, versión y autoría.
-- Una activa con menos de dos puestos vigentes no puede operar: entra inactiva y queda anotado en su historial.
INSERT INTO position_draw_group(id, instance_country_id, client_id, company_id, name, enabled, enabled_at, effective_after, version,
                                legacy_point_id, created_by, updated_by, created_at, updated_at)
SELECT gen_random_uuid(), c.instance_country_id, s.client_id, p.company_id, left('Sorteo de puestos - ' || p.name, 120),
       c.enabled AND m.n >= 2, c.enabled_at, c.enabled_at, c.version, c.point_id,
       coalesce((SELECT h.changed_by FROM point_draw_config_history h
                 WHERE h.instance_country_id=c.instance_country_id AND h.point_id=c.point_id ORDER BY h.created_at LIMIT 1), c.updated_by),
       c.updated_by, c.created_at, c.updated_at
FROM point_draw_config c
JOIN point p ON p.id=c.point_id AND p.instance_country_id=c.instance_country_id AND p.company_id IS NOT NULL
JOIN service s ON s.id=p.service_id AND s.instance_country_id=p.instance_country_id
CROSS JOIN LATERAL (SELECT count(*) AS n FROM point_draw_post dp JOIN post po ON po.id=dp.post_id AND po.point_id=c.point_id
                    WHERE dp.instance_country_id=c.instance_country_id AND dp.point_id=c.point_id) m;

-- Solo puestos que siguen en su punto (los únicos que el sorteo por punto tomaba en cuenta).
INSERT INTO position_draw_group_post(id, instance_country_id, group_id, post_id, created_at, updated_at)
SELECT gen_random_uuid(), dp.instance_country_id, g.id, dp.post_id, dp.created_at, dp.updated_at
FROM point_draw_post dp
JOIN post po ON po.id=dp.post_id AND po.point_id=dp.point_id
JOIN position_draw_group g ON g.instance_country_id=dp.instance_country_id AND g.legacy_point_id=dp.point_id;

INSERT INTO position_draw_group_history(id, instance_country_id, group_id, action, reason, enabled_before, enabled_after, name_after,
                                        post_count, changed_by, created_at, updated_at)
SELECT gen_random_uuid(), h.instance_country_id, g.id, CASE WHEN h.enabled THEN 'ENABLED' ELSE 'DISABLED' END, h.reason, NOT h.enabled, h.enabled,
       g.name, h.post_count, h.changed_by, h.created_at, h.updated_at
FROM point_draw_config_history h
JOIN position_draw_group g ON g.instance_country_id=h.instance_country_id AND g.legacy_point_id=h.point_id;

INSERT INTO position_draw_group_history(id, instance_country_id, group_id, action, reason, version_before, version_after, enabled_before,
                                        enabled_after, name_after, post_count, changed_by, created_at, updated_at)
SELECT gen_random_uuid(), g.instance_country_id, g.id, 'MIGRATED',
       'La configuración del punto pasó a este sorteo con los mismos puestos.'
       || CASE WHEN c.enabled AND NOT g.enabled THEN ' Estaba activa con menos de dos puestos vigentes: queda inactiva hasta revisarla.' ELSE '' END
       || CASE WHEN x.n > 0 THEN ' No se incluyeron ' || x.n || ' puestos que ya no pertenecen al punto.' ELSE '' END,
       c.version, g.version, c.enabled, g.enabled, g.name,
       (SELECT count(*) FROM position_draw_group_post gp WHERE gp.group_id=g.id), 'SISTEMA:MIGRACION', now(), now()
FROM position_draw_group g
JOIN point_draw_config c ON c.instance_country_id=g.instance_country_id AND c.point_id=g.legacy_point_id
CROSS JOIN LATERAL (SELECT count(*) AS n FROM point_draw_post dp JOIN post po ON po.id=dp.post_id AND po.point_id<>dp.point_id
                    WHERE dp.instance_country_id=c.instance_country_id AND dp.point_id=c.point_id) x;

-- Los días ya resueltos por punto cuentan como resueltos por su grupo: no se vuelven a sortear después del despliegue.
UPDATE shift_draw d SET draw_group_id=g.id
FROM position_draw_group g WHERE g.instance_country_id=d.instance_country_id AND g.legacy_point_id=d.point_id;

-- Dos grupos del mismo punto tienen cada uno su resultado del día: la unicidad pasa de punto/día a grupo/día.
DO $$
DECLARE c text;
BEGIN
    SELECT conname INTO c FROM pg_constraint WHERE conrelid='shift_draw'::regclass AND contype='u';
    IF c IS NOT NULL THEN EXECUTE format('ALTER TABLE shift_draw DROP CONSTRAINT %I', c); END IF;
END $$;
ALTER TABLE shift_draw ADD CONSTRAINT ux_shift_draw_group_day UNIQUE (instance_country_id, draw_group_id, relevo_key);
CREATE INDEX ix_shift_draw_point_day ON shift_draw(instance_country_id, point_id, relevo_key);
