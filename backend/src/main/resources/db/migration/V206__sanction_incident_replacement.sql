ALTER TABLE sanction
    ADD COLUMN replacement_persona_id bigint,
    ADD COLUMN replacement_resolved boolean NOT NULL DEFAULT false;
