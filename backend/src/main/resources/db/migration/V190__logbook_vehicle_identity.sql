-- Una placa identifica una sola ficha VHL; los ingresos anteriores conservan su propio registro.
create table logbook_vehicle (
    id uuid primary key,
    instance_country_id uuid not null,
    plate varchar(30) not null,
    plate_normalized varchar(30) not null,
    created_at timestamptz not null default current_timestamp,
    constraint uq_logbook_vehicle_plate unique (instance_country_id, plate_normalized),
    constraint uq_logbook_vehicle_tenant_id unique (instance_country_id, id)
);

alter table operator_logbook_record add column vehicle_id uuid;
alter table operator_logbook_record add constraint fk_operator_logbook_vehicle
    foreign key (instance_country_id, vehicle_id) references logbook_vehicle(instance_country_id, id);
create index ix_operator_logbook_vehicle_history
    on operator_logbook_record(instance_country_id, vehicle_id, captured_at desc)
    where vehicle_id is not null;
create index ix_operator_logbook_vehicle_inside
    on operator_logbook_record(instance_country_id, point_id, vehicle_id)
    where vehicle_id is not null and status = 'INSIDE';

-- Vincula el historial existente cuando el campo de la acreditación contiene una placa.
with plates as (
    select r.id as record_id, r.instance_country_id, btrim(value.value) as plate,
           upper(regexp_replace(value.value, '[^A-Za-z0-9]', '', 'g')) as plate_normalized
    from operator_logbook_record r
    join logbook_protocol protocol on protocol.id = r.protocol_id and protocol.instance_country_id = r.instance_country_id
    join lateral jsonb_each_text(r.field_values_json::jsonb) value on true
    join logbook_protocol_field field on field.id::text = value.key and field.instance_country_id = r.instance_country_id
    where protocol.object_type = 'VHL' and lower(field.name) like '%placa%'
      and btrim(value.value) <> ''
), distinct_plates as (
    select distinct on (instance_country_id, plate_normalized)
           instance_country_id, plate, plate_normalized
    from plates where plate_normalized <> ''
    order by instance_country_id, plate_normalized, plate
)
insert into logbook_vehicle(id, instance_country_id, plate, plate_normalized)
select gen_random_uuid(), instance_country_id, plate, plate_normalized from distinct_plates
on conflict (instance_country_id, plate_normalized) do nothing;

with plates as (
    select distinct on (r.id) r.id as record_id, r.instance_country_id,
           upper(regexp_replace(value.value, '[^A-Za-z0-9]', '', 'g')) as plate_normalized
    from operator_logbook_record r
    join logbook_protocol protocol on protocol.id = r.protocol_id and protocol.instance_country_id = r.instance_country_id
    join lateral jsonb_each_text(r.field_values_json::jsonb) value on true
    join logbook_protocol_field field on field.id::text = value.key and field.instance_country_id = r.instance_country_id
    where protocol.object_type = 'VHL' and lower(field.name) like '%placa%'
    order by r.id, field.id
)
update operator_logbook_record r set vehicle_id = vehicle.id
from plates, logbook_vehicle vehicle
where plates.record_id = r.id and plates.instance_country_id = r.instance_country_id
  and vehicle.instance_country_id = plates.instance_country_id
  and vehicle.plate_normalized = plates.plate_normalized;
