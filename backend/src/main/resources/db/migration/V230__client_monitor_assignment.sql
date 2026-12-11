-- Reparto de monitoristas a los usuarios del CCC (IF19, SGI_CCC_SGI_COM_0019_v001).
-- Un usuario del CCC (sub de IDENT) que entra a un cliente queda asignado a un monitorista de turno hasta que ese turno
-- termina (ends_at). Se elige entre los monitoristas de los Puntos del cliente que están de turno (o, sin ninguno, los de
-- turno de las Compañías de esos Puntos) al que menos usuarios tiene asignados en ese momento; si empatan, al azar.
-- Las filas no se borran: released_at y release_reason dejan el historial para auditoría.
CREATE TABLE client_monitor_assignment (
    id                  uuid         PRIMARY KEY,
    instance_country_id uuid         NOT NULL,
    user_subject        varchar(120) NOT NULL,
    user_email          varchar(320),
    client_id           uuid         NOT NULL,
    employee_id         uuid         NOT NULL,
    source              varchar(20)  NOT NULL CHECK (source IN ('POINT_MONITOR', 'COMPANY')),
    assigned_at         timestamptz  NOT NULL,
    ends_at             timestamptz  NOT NULL,
    released_at         timestamptz,
    release_reason      varchar(40)  CHECK (release_reason IN ('SHIFT_ENDED', 'OFF_SHIFT', 'NOT_ELIGIBLE'))
);

-- Una sola asignación abierta por usuario y cliente.
CREATE UNIQUE INDEX ux_client_monitor_assignment_open
    ON client_monitor_assignment (instance_country_id, user_subject, client_id) WHERE released_at IS NULL;

-- Carga de cada monitorista: asignaciones abiertas que no han vencido.
CREATE INDEX ix_client_monitor_assignment_load
    ON client_monitor_assignment (instance_country_id, employee_id, ends_at) WHERE released_at IS NULL;
