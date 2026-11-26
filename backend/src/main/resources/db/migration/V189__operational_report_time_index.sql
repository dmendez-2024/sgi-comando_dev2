-- Novedades de SGI Comando paginadas en el servidor: ordenan y filtran por fecha del hecho en todo el alcance. Los índices
-- existentes empiezan por empleado o por punto y obligaban a recorrer y ordenar todos los reportes.
create index if not exists ix_operator_report_tenant_occurred
    on operator_operational_report (instance_country_id, occurred_at desc, id);
