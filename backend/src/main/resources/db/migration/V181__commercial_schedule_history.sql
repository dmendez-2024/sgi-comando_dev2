-- Superseded occurrences remain referenced by their original assignments/events.
-- Only the current required occurrence owns the template/date key.
DROP INDEX ux_shift_occurrence_template_date;
CREATE UNIQUE INDEX ux_shift_occurrence_template_date
  ON shift_occurrence(instance_country_id, template_id, local_date)
  WHERE template_id IS NOT NULL AND required = true;

-- Prevent opening a plan from materializing an updated schedule today/in the past.
ALTER TABLE post_shift_template ADD COLUMN effective_from_date date;
