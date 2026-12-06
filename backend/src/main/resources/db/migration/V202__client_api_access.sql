-- CR-SGI_COM-0001 · API de lectura para SGI Client Command Center (SGI_CCC_SGI_COM_0001_v001 a 0009_v001, una interconexión por servicio).
-- Aditiva: una tabla nueva y una columna nullable. Ninguna tabla existente cambia de significado.

-- 1. Registro de consultas del CCC (CR §4.2: "Toda consulta queda en la auditoría de Comando con X-User-Subject,
--    X-User-Email, la interfaz y X-Correlation-Id"). Va aparte de audit_event para no llenar la pantalla Auditoría:
--    el CCC consulta cada 15 a 60 s por usuario. Se purga a los sgi.client-api.access-retention-days (90 por defecto).
create table client_api_access (
    id bigserial primary key,
    instance_country_id uuid not null,
    occurred_at timestamptz not null default now(),
    interface_id varchar(40) not null,
    http_status smallint not null,
    error_code varchar(40),
    correlation_id varchar(80),
    service_client_id varchar(120),
    user_subject varchar(120),
    user_email varchar(254),
    user_role varchar(40),
    user_persona_id varchar(64),
    point_id uuid,
    resource_id varchar(80),
    result_count integer,
    duration_ms integer
);
create index client_api_access_time_idx on client_api_access(instance_country_id, occurred_at desc);
create index client_api_access_subject_idx on client_api_access(instance_country_id, user_subject, occurred_at desc);

comment on table client_api_access is
    'Consultas de SGI Client Command Center a la API /api/v1/client (CR-SGI_COM-0001). Solo inserción y purga por antigüedad.';

-- 2. Rol semántico de un campo de Bitácora (CR §5.6): dice qué campo es el nombre, el documento, la empresa, etc.,
--    para que IF05 entregue campos fijos. Nullable: sin rol, el campo solo se muestra en Comando como hoy.
alter table logbook_protocol_field add column semantic_role varchar(32);
alter table logbook_protocol_field add constraint logbook_protocol_field_semantic_role_check check (
    semantic_role is null or semantic_role in
        ('SUBJECT_NAME','IDENTITY_DOCUMENT','COMPANY','RESPONSIBLE','DESCRIPTION','REASON','AUTHORIZED_BY'));

comment on column logbook_protocol_field.semantic_role is
    'Rol del campo para la API del CCC (IF05): SUBJECT_NAME, IDENTITY_DOCUMENT, COMPANY, RESPONSIBLE, DESCRIPTION, REASON o AUTHORIZED_BY.';
