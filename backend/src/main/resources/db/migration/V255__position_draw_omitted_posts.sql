-- Puestos del sorteo que no se intercambiaron ese día y su motivo (JSON). Null en los resultados anteriores a este registro.
ALTER TABLE shift_draw ADD COLUMN omitted_json text;
