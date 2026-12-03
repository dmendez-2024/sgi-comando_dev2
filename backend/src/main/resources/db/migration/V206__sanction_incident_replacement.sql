ALTER TABLE sanction
    ADD COLUMN IF NOT EXISTS replacement_persona_id bigint,
    ADD COLUMN IF NOT EXISTS replacement_resolved boolean NOT NULL DEFAULT false;
