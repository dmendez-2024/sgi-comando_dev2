-- Salida tardía de Bitácora: una salida que el agente no registró a tiempo y se cierra después (p. ej. cuando la
-- persona vuelve y su ingreso anterior sigue abierto). Se guarda con la hora real del cierre y un motivo obligatorio,
-- para que la Bitácora no la muestre como una salida normal.
alter table operator_logbook_record
    add column if not exists late_exit boolean not null default false,
    add column if not exists late_exit_reason varchar(300);
