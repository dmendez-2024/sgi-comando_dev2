-- Keep full local inventory reports even when no novelty requires delivery to RRMM.
DO $$
DECLARE constraint_name text;
BEGIN
  FOR constraint_name IN SELECT conname FROM pg_constraint
    WHERE conrelid='inventory_report'::regclass AND contype='c'
      AND pg_get_constraintdef(oid) LIKE '%delivery_status%'
  LOOP
    EXECUTE format('ALTER TABLE inventory_report DROP CONSTRAINT %I', constraint_name);
  END LOOP;
END $$;
ALTER TABLE inventory_report ADD CONSTRAINT ck_inventory_report_delivery_status
  CHECK (delivery_status IN ('PENDING','DELIVERED','FAILED','NOT_REQUIRED'));
