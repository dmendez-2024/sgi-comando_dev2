ALTER TABLE coordination_post
  DROP CONSTRAINT IF EXISTS ck_coordination_post_format,
  DROP CONSTRAINT IF EXISTS ck_coordination_post_rotation,
  DROP CONSTRAINT IF EXISTS ck_coordination_post_format_rotation;

ALTER TABLE coordination_post
  ADD CONSTRAINT ck_coordination_post_format
    CHECK(format IN ('24/7','12/7','12/6','12/5')),
  ADD CONSTRAINT ck_coordination_post_rotation
    CHECK(rotation IN ('6-2','6-1','5-2')),
  ADD CONSTRAINT ck_coordination_post_format_rotation
    CHECK(
      (format IN ('24/7','12/7') AND rotation='6-2') OR
      (format='12/6' AND rotation='6-1') OR
      (format='12/5' AND rotation='5-2')
    );