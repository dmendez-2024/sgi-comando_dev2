-- Sanción a personas de Coordinación (Supervisión o Monitoreo): su Puesto no tiene Punto ni cliente.
-- Cada sanción lleva el Punto del cliente o el Puesto de Coordinación, nunca ambos ni ninguno.
ALTER TABLE sanction ALTER COLUMN point_id DROP NOT NULL;
ALTER TABLE sanction ADD COLUMN coordination_post_id uuid REFERENCES coordination_post(id);
ALTER TABLE sanction ADD CONSTRAINT ck_sanction_place CHECK (
    (point_id IS NOT NULL AND coordination_post_id IS NULL)
    OR (point_id IS NULL AND post_id IS NULL AND coordination_post_id IS NOT NULL));
