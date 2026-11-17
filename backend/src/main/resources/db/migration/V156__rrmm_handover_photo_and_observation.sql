-- RRMM handovers: 2000-character observations and revocable links to one attached photo.
ALTER TABLE inventory_report_item ALTER COLUMN observation TYPE varchar(2000);
ALTER TABLE inventory_report_item
  ADD COLUMN rrmm_photo_token_hash char(64),
  ADD COLUMN rrmm_photo_evidence_id uuid REFERENCES evidence_object(id);
