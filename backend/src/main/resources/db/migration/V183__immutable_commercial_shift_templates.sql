-- An operational schedule revision has its own identity. Historical occurrences
-- keep referencing the previous template and its original hours/calendar.
ALTER TABLE post_shift_template
  DROP CONSTRAINT post_shift_template_instance_country_id_post_id_shift_code_key;
CREATE UNIQUE INDEX ux_post_shift_template_current_code
  ON post_shift_template(instance_country_id, post_id, shift_code)
  WHERE active = true;
