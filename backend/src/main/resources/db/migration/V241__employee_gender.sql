-- Código de género recibido desde SIC:DHO. Se conserva sin traducción.
ALTER TABLE employee_operational_snapshot
  ADD COLUMN genero varchar(32);

COMMENT ON COLUMN employee_operational_snapshot.genero
  IS 'Código de género suministrado por SIC:DHO, sin traducción local.';
