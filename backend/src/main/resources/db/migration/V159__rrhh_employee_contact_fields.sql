-- Celular opcional recibido desde DHO; no se completa con datos inferidos.
ALTER TABLE employee_operational_snapshot
    ADD COLUMN mobile_phone VARCHAR(16);
