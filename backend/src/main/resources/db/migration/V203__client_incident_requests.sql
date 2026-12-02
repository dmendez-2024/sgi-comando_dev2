alter table operator_operational_report
    alter column username type varchar(254),
    add column latitude double precision,
    add column longitude double precision,
    add column accuracy_m double precision check (accuracy_m between 0 and 10000),
    add column location_source varchar(16) check (location_source in ('DEVICE','MAP')),
    add column location_flag varchar(40) check (location_flag = 'OUT_OF_RADIUS'),
    drop constraint ck_operator_report_origin_context,
    add constraint ck_operator_report_origin_context check
        (source in ('SGI_COMANDO','SGI_CCC') or (assignment_id is not null and employee_id is not null)),
    add constraint ck_operator_report_location check (
        (latitude is null and longitude is null) or
        (latitude is not null and longitude is not null and latitude between -90 and 90 and longitude between -180 and 180)),
    add constraint ck_operator_report_ccc_location check (
        source <> 'SGI_CCC' or (latitude is not null and longitude is not null and
        (latitude <> 0 or longitude <> 0) and location_source is not null));

alter table evidence_object alter column username type varchar(254);

create table client_incident_request (
    id uuid primary key,
    instance_country_id uuid not null,
    client_request_id uuid not null,
    report_id uuid not null unique references operator_operational_report(id),
    service_client_id varchar(120) not null,
    user_subject varchar(120) not null,
    user_email varchar(254) not null,
    user_role varchar(40) not null,
    user_persona_id bigint,
    correlation_id varchar(80) not null,
    payload_hash char(64) not null,
    category_id uuid not null,
    subcategory_id uuid not null,
    incident_type_id uuid,
    creation_receipt jsonb not null,
    created_at timestamptz not null default now(),
    unique(instance_country_id, client_request_id)
);
create index ix_client_incident_request_subject
    on client_incident_request(instance_country_id, user_subject, created_at desc, id);

-- V175 exige asignación y empleado para OPERATIONAL_REPORT. La excepción del CCC
-- requiere una solicitud existente y conserva el contexto de las demás evidencias.
alter table evidence_object
    add column client_incident_report_id uuid unique references client_incident_request(report_id),
    drop constraint ck_evidence_object_context,
    add constraint ck_evidence_object_context check (
        (client_incident_report_id is not null and target_type='OPERATIONAL_REPORT'
         and client_incident_report_id=event_id and event_id=target_id and incident_id is null
         and assignment_id is null and employee_id is null)
        or (client_incident_report_id is null and (
            (target_type in ('INCIDENT_DESCRIPTION','INCIDENT_RESOLUTION','INCIDENT_SANCTION')
             and incident_id is not null and incident_id=event_id and incident_id=target_id
             and assignment_id is null and employee_id is null)
            or (target_type not in ('INCIDENT_DESCRIPTION','INCIDENT_RESOLUTION','INCIDENT_SANCTION')
                and incident_id is null and assignment_id is not null and employee_id is not null)
        ))
    );
