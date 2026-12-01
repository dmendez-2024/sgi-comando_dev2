-- Respaldo de lo que VISINT había respondido antes de recalcular una revisión (POST /api/visint/recompute-credential).
-- Una fila por recálculo: guarda el tipo y el resultado anteriores tal como estaban en visual_review.
CREATE TABLE visual_review_recompute_history (
    id                          uuid PRIMARY KEY,
    review_id                   uuid NOT NULL REFERENCES visual_review(id),
    instance_country_id         uuid NOT NULL,
    recomputed_at               timestamptz NOT NULL DEFAULT now(),
    reason                      varchar(60) NOT NULL,
    old_validation_type         varchar(16) NOT NULL,
    new_validation_type         varchar(16) NOT NULL,
    old_status                  varchar(24) NOT NULL,
    old_result                  varchar(8),
    old_findings                varchar(1000),
    old_matched_standard_image_id uuid,
    old_reason_code             varchar(60),
    old_model_version           varchar(120),
    old_quality_valid           boolean,
    old_quality_score           double precision,
    old_match_compatible        boolean,
    old_match_score             double precision,
    old_visint_external_id      varchar(120),
    old_attempts                integer NOT NULL,
    old_last_error              varchar(500),
    old_requested_at            timestamptz,
    old_reviewed_at             timestamptz
);
CREATE INDEX ix_visual_review_recompute_history_review ON visual_review_recompute_history(review_id, recomputed_at DESC);
