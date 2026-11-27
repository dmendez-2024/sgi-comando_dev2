-- A material photo has its own saved URL, independent of inventory condition or RRMM delivery.
ALTER TABLE evidence_object ADD COLUMN photo_url text;
CREATE INDEX ix_inventory_evidence_object_key ON evidence_object(instance_country_id,object_key)
  WHERE target_type='INVENTORY_ASSET';
