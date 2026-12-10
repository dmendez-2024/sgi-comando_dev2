-- Dates supplied by SIC:DHO. Unknown values remain NULL; technical timestamps
-- and membership changes must never be used as birth/employment dates.
ALTER TABLE employee_operational_snapshot
  ADD COLUMN birth_date date,
  ADD COLUMN employment_start_date date,
  ADD CONSTRAINT ck_employee_birth_before_employment
    CHECK (birth_date IS NULL OR employment_start_date IS NULL OR birth_date <= employment_start_date);

COMMENT ON COLUMN employee_operational_snapshot.birth_date
  IS 'Birth date supplied by SIC:DHO, used to calculate completed years of age.';
COMMENT ON COLUMN employee_operational_snapshot.employment_start_date
  IS 'Employment start date supplied by SIC:DHO, used for Rango de servicio.';
